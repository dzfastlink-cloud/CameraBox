package com.camerabox.box

import android.content.Context
import android.hardware.usb.UsbDevice
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * كاميرات UVC لا تظهر في Camera2 على كثير من أجهزة البوكس، لذلك نستخدم مكتبة AUSBC.
 * نستدعيها بالانعكاس (reflection) حتى لا يتعطل البناء إن اختلفت تواقيع الدوال بين الإصدارات،
 * وأي مشكلة تظهر نصًا في حالة التطبيق.
 */
class UvcCapture(
    private val ctx: Context,
    private val onFrame: (data: ByteArray, w: Int, h: Int) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private var client: Any? = null
    private var camera: Any? = null
    private val requested = HashSet<Int>()
    @Volatile private var gotFrame = false

    private val reqW = 640
    private val reqH = 480
    private val guesses = listOf(
        640 to 480, 1280 to 720, 320 to 240, 800 to 600, 1920 to 1080,
        352 to 288, 160 to 120, 1024 to 768, 1280 to 960
    )

    private fun proxy(type: Class<*>, f: (name: String, args: Array<out Any?>) -> Unit): Any =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type), InvocationHandler { p, m, a ->
            val args: Array<out Any?> = a ?: emptyArray()
            when (m.name) {
                "hashCode" -> System.identityHashCode(p)
                "equals" -> p === args.firstOrNull()
                "toString" -> "UvcProxy"
                else -> {
                    try {
                        f(m.name, args)
                    } catch (t: Throwable) {
                        onStatus("UVC خطأ في ${m.name}: ${t.cause ?: t}")
                    }
                    null
                }
            }
        })

    private fun find(obj: Any, name: String, argc: Int): Method =
        obj.javaClass.methods.first { it.name == name && it.parameterTypes.size == argc }

    fun start() {
        try {
            val cls = Class.forName("com.jiangdg.ausbc.MultiCameraClient")
            val ctor = cls.constructors.first {
                it.parameterTypes.size == 2 && Context::class.java.isAssignableFrom(it.parameterTypes[0])
            }
            val cb = proxy(ctor.parameterTypes[1]) { name, a ->
                when (name) {
                    "onAttachDev" -> (a.getOrNull(0) as? UsbDevice)?.let { askPermission(it) }
                    "onConnectDev" -> {
                        val d = a.getOrNull(0) as? UsbDevice
                        val blk = a.getOrNull(1)
                        if (d != null && blk != null) openCamera(d, blk)
                    }
                    "onCancelDev" -> {
                        requested.clear()
                        onStatus("لم تُمنح صلاحية USB للكاميرا. أعد تشغيل البث ووافق على الطلب")
                    }
                    "onDisConnectDec", "onDetachDec" -> {
                        requested.clear()
                        gotFrame = false
                        onStatus("انفصلت كاميرا USB")
                    }
                }
            }
            val c = ctor.newInstance(ctx, cb)
            client = c
            find(c, "register", 0).invoke(c)

            val list = find(c, "getDeviceList", 1).invoke(c, null) as? List<*>
            if (list.isNullOrEmpty()) {
                onStatus("لا توجد كاميرا USB متصلة بالبوكس")
            } else {
                list.forEach { (it as? UsbDevice)?.let { d -> askPermission(d) } }
            }
        } catch (t: Throwable) {
            onStatus("UVC: ${t.cause ?: t}")
        }
    }

    private fun askPermission(d: UsbDevice) {
        val c = client ?: return
        if (!requested.add(d.deviceId)) return
        onStatus("بانتظار صلاحية USB: وافق على الطلب في الشاشة")
        find(c, "requestPermission", 1).invoke(c, d)
    }

    private fun openCamera(d: UsbDevice, ctrl: Any) {
        stopCamera()
        val cam = Class.forName("com.jiangdg.ausbc.camera.CameraUVC")
            .getConstructor(Context::class.java, UsbDevice::class.java)
            .newInstance(ctx, d)
        camera = cam
        find(cam, "setUsbControlBlock", 1).invoke(cam, ctrl)

        val addCb = find(cam, "addPreviewDataCallBack", 1)
        addCb.invoke(cam, proxy(addCb.parameterTypes[0]) { name, a ->
            if (name == "onPreviewData") handleFrame(a)
        })

        runCatching {
            val setState = find(cam, "setCameraStateCallBack", 1)
            setState.invoke(cam, proxy(setState.parameterTypes[0]) { name, a ->
                if (name == "onCameraState" && !gotFrame) {
                    onStatus("UVC: ${a.getOrNull(1)} ${a.getOrNull(2) ?: ""}")
                }
            })
        }

        val builder = Class.forName("com.jiangdg.ausbc.camera.bean.CameraRequest\$Builder")
            .getConstructor().newInstance()
        find(builder, "setPreviewWidth", 1).invoke(builder, reqW)
        find(builder, "setPreviewHeight", 1).invoke(builder, reqH)
        val req = find(builder, "create", 0).invoke(builder)

        onStatus("جارٍ فتح كاميرا USB...")
        find(cam, "openCamera", 2).invoke(cam, null, req)
    }

    private fun handleFrame(a: Array<out Any?>) {
        val data = a.firstOrNull { it is ByteArray } as? ByteArray ?: return
        val fmt = a.firstOrNull { it is Enum<*> }?.toString()
        if (fmt != null && !fmt.contains("NV21", ignoreCase = true)) {
            onStatus("صيغة الإطار $fmt غير مدعومة بعد")
            return
        }
        val ints = a.filterIsInstance<Int>()
        var w = ints.getOrNull(0) ?: 0
        var h = ints.getOrNull(1) ?: 0
        if (w * h * 3 / 2 != data.size) {
            val g = guesses.firstOrNull { it.first * it.second * 3 / 2 == data.size } ?: return
            w = g.first
            h = g.second
        }
        gotFrame = true
        onFrame(data, w, h)
    }

    private fun stopCamera() {
        camera?.let { c -> runCatching { find(c, "closeCamera", 0).invoke(c) } }
        camera = null
    }

    fun stop() {
        stopCamera()
        val c = client ?: return
        runCatching { find(c, "unRegister", 0).invoke(c) }
        runCatching { find(c, "destroy", 0).invoke(c) }
        client = null
    }
}
