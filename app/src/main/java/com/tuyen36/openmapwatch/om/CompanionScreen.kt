package com.tuyen36.openmapwatch.om

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * Trạng thái màn hình phụ do MainActivity cập nhật. Mỗi lần nội dung đổi tạo đối tượng mới và tăng version
 * để vòng chụp bản đồ biết khi nào cần làm mới ảnh.
 */
data class CompanionState(
    val version: Long = 0L,
    val navigating: Boolean = false,
    val instruction: String = "",
    val detail: String = "",
    val footer: String = "",
)

/**
 * Cầu nối trạng thái + ảnh bản đồ giữa MainActivity (chụp MapView bằng PixelCopy) và
 * CompanionScreenService (HTTP server cho BlackBerry 9800 / trình duyệt cũ).
 */
object CompanionScreen {
    const val PREFERRED_PORT = 8080
    const val PORT_TRIES = 12

    @Volatile
    var running: Boolean = false

    @Volatile
    var port: Int = 0

    @Volatile
    var lastError: String? = null

    @Volatile
    var state: CompanionState = CompanionState()

    /** Ảnh JPEG bản đồ mới nhất (480×360), do MainActivity chụp từ MapView. */
    @Volatile
    var mapJpeg: ByteArray? = null

    @Volatile
    var mapJpegAt: Long = 0L

    /** Chỉ tăng version khi nội dung hiển thị thực sự thay đổi. */
    fun publish(navigating: Boolean, instruction: String, detail: String, footer: String) {
        val cur = state
        if (cur.version > 0 && cur.navigating == navigating && cur.instruction == instruction &&
            cur.detail == detail && cur.footer == footer
        ) {
            return
        }
        state = CompanionState(
            version = cur.version + 1,
            navigating = navigating,
            instruction = instruction,
            detail = detail,
            footer = footer,
        )
    }

    /** Danh sách URL để mở trên trình duyệt của điện thoại BlackBerry / máy khác cùng mạng. */
    fun urls(): List<String> {
        val p = port
        if (!running || p <= 0) return emptyList()
        val result = ArrayList<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return result
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        val url = "http://$host:$p/"
                        if (!result.contains(url)) result.add(url)
                    }
                }
            }
        } catch (e: Exception) {
            // Bỏ qua lỗi liệt kê giao diện mạng.
        }
        return result
    }
}

/**
 * Foreground service màn hình phụ:
 * - Mở HTTP server nhỏ (cổng 8080..8091) trong mạng WiFi/hotspot.
 * - "/" là trang HTML siêu nhẹ cho trình duyệt BlackBerry OS 6 (ảnh bản đồ + chỉ dẫn).
 * - "/map.jpg" trả ảnh JPEG mới nhất do MainActivity chụp từ MapView bằng PixelCopy.
 * - "/info.txt" trả phần HTML chỉ dẫn để trang tự cập nhật không cần tải lại toàn bộ.
 */
@SuppressLint("LogNotTimber")
class CompanionScreenService : Service() {

    @Volatile
    private var serverSocket: ServerSocket? = null

    private val activeClients = AtomicInteger(0)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        if (CompanionScreen.running) {
            updateNotification()
            return START_NOT_STICKY
        }
        CompanionScreen.mapJpeg = null
        CompanionScreen.mapJpegAt = 0L
        startServer()
        if (!CompanionScreen.running) {
            // Không bind được cổng HTTP.
            stopSelf()
            return START_NOT_STICKY
        }
        updateNotification()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            // Bỏ qua.
        }
        serverSocket = null
        CompanionScreen.running = false
        CompanionScreen.port = 0
        CompanionScreen.mapJpeg = null
        CompanionScreen.mapJpegAt = 0L
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // =====================================================================
    //  FOREGROUND NOTIFICATION
    // =====================================================================

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.companion_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                )
                channel.description = getString(R.string.companion_channel_desc)
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            if (hasLocationPermission()) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            startForeground(NOTIFICATION_ID, notification, types)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CompanionScreenService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val url = CompanionScreen.urls().firstOrNull()
            ?: "http://<ip>:${CompanionScreen.port}/"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_companion_notif)
            .setContentTitle(getString(R.string.companion_running_title))
            .setContentText(getString(R.string.companion_notification_text, url))
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.companion_stop), stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification() {
        if (!CompanionScreen.running) return
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            // Android 13+ có thể chưa có quyền POST_NOTIFICATIONS; service vẫn chạy.
        }
    }

    // =====================================================================
    //  HTTP SERVER
    // =====================================================================

    private fun startServer() {
        var bound: ServerSocket? = null
        var boundPort = 0
        val start = CompanionScreen.PREFERRED_PORT
        for (p in start until start + CompanionScreen.PORT_TRIES) {
            var ss: ServerSocket? = null
            try {
                ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress("0.0.0.0", p), 8)
                bound = ss
                boundPort = p
                break
            } catch (e: Exception) {
                // Cổng đã bị dùng — đóng socket thử rồi thử cổng kế tiếp.
                try {
                    ss?.close()
                } catch (ignored: Exception) {
                    // Bỏ qua.
                }
            }
        }
        if (bound == null) {
            CompanionScreen.lastError = getString(R.string.companion_port_error)
            CompanionScreen.running = false
            CompanionScreen.port = 0
            return
        }
        serverSocket = bound
        CompanionScreen.port = boundPort
        CompanionScreen.lastError = null
        CompanionScreen.running = true
        val socket = bound
        Thread({ acceptLoop(socket) }, "companion-http").start()
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            val client = try {
                ss.accept()
            } catch (e: IOException) {
                if (ss.isClosed) break else continue
            }
            // Giới hạn số kết nối đồng thời để mạng LAN không mở được quá nhiều luồng.
            if (activeClients.incrementAndGet() > MAX_HTTP_CLIENTS) {
                activeClients.decrementAndGet()
                try {
                    client.close()
                } catch (e: Exception) {
                    // Bỏ qua.
                }
                continue
            }
            Thread({
                try {
                    handleClient(client)
                } finally {
                    activeClients.decrementAndGet()
                }
            }, "companion-http-client").start()
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 5000
            val input = socket.getInputStream()
            val reader = BufferedReader(InputStreamReader(input, Charsets.US_ASCII))
            val requestLine = reader.readLine() ?: return
            // Đọc hết phần header.
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val path = parts[1].substringBefore('?')
            val out = BufferedOutputStream(socket.getOutputStream())
            when (path) {
                "/", "/index.html" -> sendResponse(
                    out, 200, "OK", "text/html; charset=utf-8",
                    buildPage().toByteArray(Charsets.UTF_8),
                )
                "/map.jpg" -> {
                    val jpeg = CompanionScreen.mapJpeg
                    if (jpeg != null) {
                        sendResponse(out, 200, "OK", "image/jpeg", jpeg)
                    } else {
                        sendResponse(
                            out, 503, "Service Unavailable", "text/plain; charset=utf-8",
                            "Dang tai ban do".toByteArray(Charsets.US_ASCII),
                        )
                    }
                }
                "/info.txt" -> sendResponse(
                    out, 200, "OK", "text/html; charset=utf-8",
                    buildInfoHtml().toByteArray(Charsets.UTF_8),
                )
                "/favicon.ico" -> sendResponse(out, 204, "No Content", "image/x-icon", ByteArray(0))
                else -> sendResponse(
                    out, 404, "Not Found", "text/plain; charset=utf-8",
                    "Not found".toByteArray(Charsets.US_ASCII),
                )
            }
            out.flush()
        } catch (e: Exception) {
            // Kết nối bị ngắt giữa chừng — bỏ qua.
        } finally {
            try {
                socket.close()
            } catch (e: Exception) {
                // Bỏ qua.
            }
        }
    }

    private fun sendResponse(
        out: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
    ) {
        val header = "HTTP/1.1 $code $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store, no-cache, must-revalidate\r\n" +
            "Pragma: no-cache\r\n" +
            "Expires: 0\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.US_ASCII))
        out.write(body)
    }

    // =====================================================================
    //  HTML (siêu nhẹ cho trình duyệt BBOS 6)
    // =====================================================================

    private fun escapeHtml(text: String): String {
        val sb = StringBuilder(text.length + 16)
        for (c in text) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\n', '\r' -> sb.append(' ')
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun buildInfoHtml(): String {
        val s = CompanionScreen.state
        val ins = escapeHtml(s.instruction.ifBlank { getString(R.string.app_name) })
        val det = escapeHtml(s.detail)
        val ftr = escapeHtml(s.footer)
        return "<div id=\"top\"><div id=\"ins\">$ins</div><div id=\"det\">$det</div></div>" +
            "<div id=\"btm\"><span id=\"attr\">&copy; OpenStreetMap</span><span id=\"ftr\">$ftr</span></div>"
    }

    private fun buildPage(): String {
        val info = buildInfoHtml()
        val ver = CompanionScreen.mapJpegAt
        return "<!DOCTYPE html>\n" +
            "<html><head>\n" +
            "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=utf-8\" />\n" +
            "<meta name=\"viewport\" content=\"width=480, user-scalable=no\" />\n" +
            "<title>OpenMapWatch OM</title>\n" +
            "<noscript><meta http-equiv=\"refresh\" content=\"2\" /></noscript>\n" +
            "<style type=\"text/css\">\n" +
            "html,body{margin:0;padding:0;background:#0b0f14;color:#ffffff;font-family:Arial,Helvetica,sans-serif;overflow:hidden;}\n" +
            "#wrap{position:relative;width:480px;height:360px;overflow:hidden;}\n" +
            "#map{position:absolute;left:0;top:0;width:480px;height:360px;border:0;}\n" +
            "#hud{position:absolute;left:0;top:0;width:480px;height:360px;}\n" +
            "#top{position:absolute;left:0;top:0;width:464px;padding:5px 8px 6px 8px;background:#0e141b;background:rgba(12,18,25,0.88);}\n" +
            "#ins{font-size:18px;font-weight:bold;line-height:22px;color:#FFD54F;}\n" +
            "#det{font-size:13px;line-height:17px;color:#ffffff;margin-top:2px;}\n" +
            "#btm{position:absolute;left:0;bottom:0;width:464px;padding:3px 8px;background:#0e141b;background:rgba(12,18,25,0.82);font-size:12px;line-height:16px;color:#ECEFF1;}\n" +
            "#attr{float:right;color:#90A4AE;font-size:10px;}\n" +
            "</style>\n" +
            "</head>\n" +
            "<body>\n" +
            "<div id=\"wrap\">\n" +
            "<img id=\"map\" src=\"/map.jpg?v=$ver\" width=\"480\" height=\"360\" alt=\"\" />\n" +
            "<div id=\"hud\">$info</div>\n" +
            "</div>\n" +
            "<script type=\"text/javascript\">\n" +
            "var omwT=0;\n" +
            "function omwTick(){\n" +
            "  omwT++;\n" +
            "  try{document.getElementById('map').src='/map.jpg?t='+omwT;}catch(e){}\n" +
            "  try{\n" +
            "    var x=new XMLHttpRequest();\n" +
            "    x.open('GET','/info.txt?t='+omwT,true);\n" +
            "    x.onreadystatechange=function(){\n" +
            "      if(x.readyState==4&&x.status==200){\n" +
            "        try{document.getElementById('hud').innerHTML=x.responseText;}catch(e){}\n" +
            "      }\n" +
            "    };\n" +
            "    x.send(null);\n" +
            "  }catch(e){}\n" +
            "}\n" +
            "setInterval(omwTick,1500);\n" +
            "</script>\n" +
            "</body></html>"
    }

    companion object {
        const val ACTION_STOP = "com.tuyen36.openmapwatch.om.action.STOP_COMPANION"

        private const val CHANNEL_ID = "companion_screen"
        private const val NOTIFICATION_ID = 4201
        private const val MAX_HTTP_CLIENTS = 8
    }
}
