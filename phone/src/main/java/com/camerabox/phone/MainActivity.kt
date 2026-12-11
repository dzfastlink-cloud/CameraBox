package com.camerabox.phone

import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : ComponentActivity() {

    private lateinit var web: WebView
    private lateinit var hint: TextView

    // يقبل فقط عناوين الشبكات المنزلية الخاصة، حتى لا يفتح رمز QR مزيف موقعًا خارجيًا.
    private val allowed = Regex("""^http://(192\.168|10|172\.(1[6-9]|2\d|3[01]))(\.\d{1,3}){1,2}:\d{2,5}/\?t=[0-9a-f]+$""")

    private val scan = registerForActivityResult(ScanContract()) { r ->
        val text = r.contents ?: return@registerForActivityResult
        if (allowed.matches(text)) {
            getSharedPreferences("p", MODE_PRIVATE).edit().putString("url", text).apply()
            show(text)
        } else {
            Toast.makeText(this, "هذا الرمز ليس لكاميرا منزلية", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(Button(this).apply {
            text = "مسح الرمز"
            setOnClickListener {
                scan.launch(
                    ScanOptions().setPrompt("وجّه الكاميرا نحو الرمز على شاشة التلفاز")
                        .setBeepEnabled(false).setOrientationLocked(false)
                )
            }
        })
        bar.addView(Button(this).apply {
            text = "نسيان الكاميرا"
            setOnClickListener {
                getSharedPreferences("p", MODE_PRIVATE).edit().remove("url").apply()
                web.loadUrl("about:blank")
                hint.text = "امسح الرمز المعروض على التلفاز للبدء"
            }
        })
        root.addView(bar)

        hint = TextView(this).apply { text = "امسح الرمز المعروض على التلفاز للبدء"; setPadding(32, 24, 32, 24) }
        root.addView(hint)

        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(web)
        setContentView(root)

        getSharedPreferences("p", MODE_PRIVATE).getString("url", null)?.let { show(it) }
    }

    private fun show(url: String) {
        hint.text = "البث المباشر"
        web.loadUrl(url)
    }
}
