package com.camerabox.box

import android.content.Context
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("camerabox", Context.MODE_PRIVATE)

    /** رمز سري عشوائي يُنشأ مرة واحدة، ويلزم لأي مشاهدة. */
    fun token(c: Context): String {
        val sp = sp(c)
        sp.getString("token", null)?.let { return it }
        val bytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val t = bytes.joinToString("") { "%02x".format(it) }
        sp.edit().putString("token", t).apply()
        return t
    }

    fun resetToken(c: Context) = sp(c).edit().remove("token").apply()

    fun autostart(c: Context) = sp(c).getBoolean("autostart", false)
    fun setAutostart(c: Context, v: Boolean) = sp(c).edit().putBoolean("autostart", v).apply()

    fun localIp(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress
    } catch (e: Exception) {
        null
    }
}
