package com.camerabox.box

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * أندرويد 14 يمنع تشغيل الكاميرا من الخلفية، فنفتح الواجهة لحظة (تحتاج إذن
 * "الظهور فوق التطبيقات") وهي تبدأ البث ثم تعود للخلفية.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED && Prefs.autostart(c)) {
            try {
                c.startActivity(
                    Intent(c, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("autostart", true)
                )
            } catch (_: Exception) {
            }
        }
    }
}
