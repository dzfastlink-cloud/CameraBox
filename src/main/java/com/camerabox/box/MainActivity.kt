package com.camerabox.box

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

class MainActivity : ComponentActivity() {

    private lateinit var statusView: TextView
    private lateinit var urlView: TextView
    private lateinit var camsView: TextView
    private lateinit var qrView: ImageView
    private val ui = Handler(Looper.getMainLooper())

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                startStream()
            }
        }

    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (intent.getBooleanExtra("autostart", false)) {
            startStream()
            ui.postDelayed({ moveTaskToBack(true) }, 2500)
        }
    }

    override fun onResume() {
        super.onResume()
        ui.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(ticker)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 32)
            setBackgroundColor(Color.parseColor("#101418"))
        }
        fun tv(size: Float, color: Int = Color.WHITE) = TextView(this).apply {
            textSize = size
            setTextColor(color)
        }
        fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label
            isFocusable = true
            setOnClickListener { onClick() }
        }

        root.addView(tv(24f).apply { text = "كاميرا البوكس" })
        statusView = tv(18f, Color.parseColor("#7FE3A1")).also { root.addView(it) }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        qrView = ImageView(this).apply { layoutParams = LinearLayout.LayoutParams(420, 420) }
        row.addView(qrView)
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 0, 0, 0) }
        urlView = tv(16f).also { side.addView(it) }
        side.addView(tv(14f, Color.LTGRAY).apply { text = "امسح الرمز من تطبيق الهاتف (أو من كاميرا الهاتف لفتحه في المتصفح)" })
        row.addView(side)
        root.addView(row)

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(btn("ابدأ البث") { startStream() })
        buttons.addView(btn("أوقف البث") {
            Prefs.setAutostart(this, false)
            startService(Intent(this, StreamService::class.java).setAction(StreamService.ACTION_STOP))
        })
        buttons.addView(btn("رمز جديد") {
            Prefs.resetToken(this)
            startService(Intent(this, StreamService::class.java).setAction(StreamService.ACTION_STOP))
            refresh()
        })
        buttons.addView(btn("إذن التشغيل التلقائي") { requestOverlay() })
        root.addView(buttons)

        root.addView(tv(16f).apply { text = "الكاميرات التي يراها النظام (Camera2):"; setPadding(0, 24, 0, 0) })
        camsView = tv(14f, Color.LTGRAY).also { root.addView(it) }

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun refresh() {
        statusView.text = "الحالة: " + StreamService.status
        val ip = Prefs.localIp()
        if (ip == null) {
            urlView.text = "لا يوجد اتصال بالشبكة"
            qrView.setImageDrawable(null)
        } else {
            val url = "http://$ip:${StreamService.PORT}/?t=${Prefs.token(this)}"
            urlView.text = url
            if (qrView.tag != url) {
                qrView.setImageBitmap(qr(url, 420))
                qrView.tag = url
            }
        }
        camsView.text = listCameras()
    }

    private fun listCameras(): String = try {
        val cm = getSystemService(CameraManager::class.java)
        if (cm.cameraIdList.isEmpty()) {
            "لا شيء. إذا كانت الكاميرا تعمل في تطبيق آخر فهي على الأرجح UVC مباشرة، وسنضيف دعمها في الخطوة التالية."
        } else {
            cm.cameraIdList.joinToString("\n") { id ->
                val f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
                val name = when (f) {
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> "خارجية (USB)"
                    CameraCharacteristics.LENS_FACING_BACK -> "خلفية"
                    CameraCharacteristics.LENS_FACING_FRONT -> "أمامية"
                    else -> "غير معروفة"
                }
                "• id=$id : $name"
            }
        }
    } catch (e: Exception) {
        "تعذر القراءة: ${e.message}"
    }

    private fun startStream() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.CAMERA
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) {
            permLauncher.launch(need.toTypedArray())
            return
        }
        Prefs.setAutostart(this, true)
        ContextCompat.startForegroundService(this, Intent(this, StreamService::class.java))
    }

    private fun requestOverlay() {
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            statusView.text = "هذا الجهاز لا يفتح شاشة الإذن. فعّله يدويًا من إعدادات التطبيقات."
        }
    }

    private fun qr(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) for (y in 0 until size) {
            bmp.setPixel(x, y, if (m[x, y]) Color.BLACK else Color.WHITE)
        }
        return bmp
    }
}
