package com.camerabox.box

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import java.io.ByteArrayOutputStream

class StreamService : Service() {

    companion object {
        const val PORT = 8080
        const val ACTION_STOP = "STOP"
        private const val CHANNEL = "stream"
        @Volatile var running = false
        @Volatile var status = "متوقف"

        fun pickCamera(cm: CameraManager): String? {
            val ids = cm.cameraIdList
            return ids.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_EXTERNAL
            } ?: ids.firstOrNull()
        }
    }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var server: MjpegServer? = null
    @Volatile private var latest: ByteArray? = null
    private var lastTs = 0L
    private var uvc: UvcCapture? = null
    private var uvcLive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "البث", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("الكاميرا تعمل")
            .setContentText("البث متاح على الشبكة المنزلية")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(1, n)
        }

        running = true
        status = "جارٍ التشغيل..."
        thread = HandlerThread("cam").also { it.start() }
        handler = Handler(thread!!.looper)

        try {
            server = MjpegServer(PORT, Prefs.token(this)) { latest }.also { it.start() }
        } catch (e: Exception) {
            status = "تعذر تشغيل الخادم: ${e.message}"
        }
        openCamera()
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun openCamera() {
        try {
            val cm = getSystemService(CameraManager::class.java)
            val id = pickCamera(cm)
            if (id == null) {
                startUvc() // الكاميرا ليست في Camera2، نجرب UVC مباشرة
                return
            }
            val map = cm.getCameraCharacteristics(id)
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            val sizes = map.getOutputSizes(ImageFormat.YUV_420_888) ?: emptyArray()
            val size = sizes.filter { it.width <= 1280 }.maxByOrNull { it.width * it.height }
                ?: sizes.minByOrNull { it.width * it.height }
            if (size == null) {
                status = "الكاميرا لا تدعم صيغة YUV"
                return
            }
            val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            r.setOnImageAvailableListener({ onFrame(it) }, handler)
            reader = r

            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    camera = d
                    startSession(d, r)
                }
                override fun onDisconnected(d: CameraDevice) {
                    d.close()
                    status = "انفصلت الكاميرا"
                }
                override fun onError(d: CameraDevice, error: Int) {
                    d.close()
                    status = "خطأ في الكاميرا (رمز $error)"
                }
            }, handler)
        } catch (e: Exception) {
            status = "خطأ: ${e.message}"
        }
    }

    @Suppress("DEPRECATION")
    private fun startSession(d: CameraDevice, r: ImageReader) {
        try {
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(r.surface) }
            d.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    try {
                        s.setRepeatingRequest(req.build(), null, handler)
                        status = "يعمل"
                    } catch (e: Exception) {
                        status = "خطأ بدء الالتقاط: ${e.message}"
                    }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    status = "فشل إعداد الكاميرا"
                }
            }, handler)
        } catch (e: Exception) {
            status = "خطأ: ${e.message}"
        }
    }

    private fun startUvc() {
        status = "نجرب كاميرا UVC..."
        uvcLive = false
        uvc = UvcCapture(applicationContext, { data, w, h -> onUvcFrame(data, w, h) }, { s -> status = s })
            .also { it.start() }
    }

    private fun onUvcFrame(data: ByteArray, w: Int, h: Int) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTs < 100) return
        lastTs = now
        val bos = ByteArrayOutputStream()
        YuvImage(data, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 70, bos)
        latest = bos.toByteArray()
        if (!uvcLive) {
            uvcLive = true
            status = "يعمل (UVC ${w}x$h)"
        }
    }

    private fun onFrame(r: ImageReader) {
        val img = r.acquireLatestImage() ?: return
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastTs < 100) return // نحو 10 إطارات في الثانية
            lastTs = now
            latest = toJpeg(img, 70)
        } catch (_: Exception) {
        } finally {
            img.close()
        }
    }

    private fun toJpeg(image: Image, quality: Int): ByteArray {
        val w = image.width
        val h = image.height
        val nv21 = ByteArray(w * h * 3 / 2)

        val yp = image.planes[0]
        val yBuf = yp.buffer
        for (row in 0 until h) {
            yBuf.position(row * yp.rowStride)
            yBuf.get(nv21, row * w, w)
        }

        val up = image.planes[1]
        val vp = image.planes[2]
        val uBuf = up.buffer
        val vBuf = vp.buffer
        var o = w * h
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                nv21[o++] = vBuf.get(row * vp.rowStride + col * vp.pixelStride)
                nv21[o++] = uBuf.get(row * up.rowStride + col * up.pixelStride)
            }
        }

        val bos = ByteArrayOutputStream()
        YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), quality, bos)
        return bos.toByteArray()
    }

    override fun onDestroy() {
        running = false
        status = "متوقف"
        try { session?.close() } catch (_: Exception) {}
        try { camera?.close() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        uvc?.stop()
        uvc = null
        server?.stop()
        thread?.quitSafely()
        latest = null
        super.onDestroy()
    }
}
