package com.camerabox.box

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * خادم HTTP صغير:
 *   /            صفحة تعرض البث
 *   /stream      بث MJPEG
 *   /snapshot    صورة واحدة
 * كل المسارات تتطلب ?t=<الرمز السري>
 */
class MjpegServer(
    private val port: Int,
    private val token: String,
    private val latest: () -> ByteArray?
) {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    @Volatile private var running = false

    fun start() {
        server = ServerSocket(port)
        running = true
        pool.execute {
            while (running) {
                try {
                    val s = server!!.accept()
                    pool.execute { handle(s) }
                } catch (e: Exception) {
                    if (!running) break
                }
            }
        }
    }

    fun stop() {
        running = false
        try { server?.close() } catch (_: Exception) {}
        pool.shutdownNow()
    }

    private fun handle(s: Socket) {
        s.use { sock ->
            try {
                sock.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                val first = reader.readLine() ?: return
                while (true) { // تجاهل بقية الترويسات
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val parts = first.split(" ")
                if (parts.size < 2 || parts[0] != "GET") return respond(sock, 405, "text/plain", "no".toByteArray())
                val target = parts[1]
                val path = target.substringBefore("?")
                val query = target.substringAfter("?", "")
                val t = query.split("&").firstOrNull { it.startsWith("t=") }?.substring(2) ?: ""
                if (!MessageDigest.isEqual(t.toByteArray(), token.toByteArray())) {
                    return respond(sock, 403, "text/plain", "forbidden".toByteArray())
                }
                when (path) {
                    "/" -> {
                        val html = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
                            "<body style='margin:0;background:#000'><img src='/stream?t=$t' style='width:100%'></body></html>"
                        respond(sock, 200, "text/html; charset=utf-8", html.toByteArray())
                    }
                    "/snapshot" -> {
                        val f = latest()
                        if (f == null) respond(sock, 503, "text/plain", "no frame".toByteArray())
                        else respond(sock, 200, "image/jpeg", f)
                    }
                    "/stream" -> stream(sock)
                    else -> respond(sock, 404, "text/plain", "not found".toByteArray())
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun respond(sock: Socket, code: Int, type: String, body: ByteArray) {
        val out = sock.getOutputStream()
        out.write(
            ("HTTP/1.1 $code X\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
                "Cache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray()
        )
        out.write(body)
        out.flush()
    }

    private fun stream(sock: Socket) {
        sock.soTimeout = 0
        val out = sock.getOutputStream()
        out.write(
            ("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=frame\r\n" +
                "Cache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray()
        )
        var last: ByteArray? = null
        while (running) {
            val f = latest()
            if (f == null || f === last) {
                Thread.sleep(30)
                continue
            }
            last = f
            out.write("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${f.size}\r\n\r\n".toByteArray())
            out.write(f)
            out.write("\r\n".toByteArray())
            out.flush() // ينتهي الحلقة بـ IOException عند إغلاق المشاهد
        }
    }
}
