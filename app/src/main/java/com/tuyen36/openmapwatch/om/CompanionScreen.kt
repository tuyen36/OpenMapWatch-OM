package com.tuyen36.openmapwatch.om

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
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
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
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

/** Ảnh chụp nhất quán của HUD + JPEG tại cùng thời điểm, dùng cho frame Bluetooth. */
data class CompanionSnapshot(
    val state: CompanionState,
    val jpeg: ByteArray?,
    val jpegAt: Long,
)

/** Trạng thái kênh Bluetooth SPP của màn hình phụ. */
enum class CompanionBluetoothState {
    OFF,
    NO_PERMISSION,
    UNSUPPORTED,
    LISTENING,
    CONNECTED,
    ERROR,
}

/**
 * Cầu nối trạng thái + ảnh bản đồ giữa MainActivity (chụp MapView bằng PixelCopy) và
 * CompanionScreenService (HTTP server + Bluetooth SPP cho BlackBerry 9800).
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

    @Volatile
    var bluetoothState: CompanionBluetoothState = CompanionBluetoothState.OFF

    @Volatile
    var bluetoothClientName: String? = null

    @Volatile
    var bluetoothError: String? = null

    @Volatile
    var bluetoothAdapterName: String? = null

    /** Chỉ tăng version khi nội dung hiển thị thực sự thay đổi. */
    @Synchronized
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

    @Synchronized
    fun updateMapJpeg(bytes: ByteArray) {
        mapJpeg = bytes
        mapJpegAt = System.currentTimeMillis()
    }

    @Synchronized
    fun clearMap() {
        mapJpeg = null
        mapJpegAt = 0L
    }

    @Synchronized
    fun snapshot(): CompanionSnapshot = CompanionSnapshot(state, mapJpeg, mapJpegAt)

    fun bluetoothStatusText(context: Context): String {
        return when (bluetoothState) {
            CompanionBluetoothState.OFF -> context.getString(R.string.companion_bt_status_off)
            CompanionBluetoothState.NO_PERMISSION -> {
                val error = bluetoothError
                if (error.isNullOrBlank()) {
                    context.getString(R.string.companion_bt_status_no_permission)
                } else {
                    context.getString(R.string.companion_bt_status_no_permission_detail, error)
                }
            }
            CompanionBluetoothState.UNSUPPORTED -> context.getString(R.string.companion_bt_status_unsupported)
            CompanionBluetoothState.LISTENING -> context.getString(R.string.companion_bt_status_listening)
            CompanionBluetoothState.CONNECTED -> context.getString(
                R.string.companion_bt_status_connected,
                bluetoothClientName ?: context.getString(R.string.companion_bt_client_default),
            )
            CompanionBluetoothState.ERROR -> context.getString(
                R.string.companion_bt_status_error,
                bluetoothError ?: context.getString(R.string.companion_error_unknown),
            )
        }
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

    @Volatile
    private var bluetoothServerSocket: BluetoothServerSocket? = null

    @Volatile
    private var bluetoothClientSocket: BluetoothSocket? = null

    @Volatile
    private var bluetoothThread: Thread? = null

    private val bluetoothLock = Any()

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
        if (intent?.action == ACTION_RETRY_BLUETOOTH && CompanionScreen.running) {
            startBluetoothServer()
            updateNotification()
            return START_NOT_STICKY
        }
        if (CompanionScreen.running) {
            startBluetoothServer()
            updateNotification()
            return START_NOT_STICKY
        }
        CompanionScreen.clearMap()
        startServer()
        if (!CompanionScreen.running) {
            // Không bind được cổng HTTP.
            stopSelf()
            return START_NOT_STICKY
        }
        startBluetoothServer()
        updateNotification()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopBluetoothServer()
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            // Bỏ qua.
        }
        serverSocket = null
        CompanionScreen.running = false
        CompanionScreen.port = 0
        CompanionScreen.clearMap()
        CompanionScreen.bluetoothState = CompanionBluetoothState.OFF
        CompanionScreen.bluetoothClientName = null
        CompanionScreen.bluetoothError = null
        CompanionScreen.bluetoothAdapterName = null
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
        val bluetooth = CompanionScreen.bluetoothStatusText(this)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_companion_notif)
            .setContentTitle(getString(R.string.companion_running_title))
            .setContentText(getString(R.string.companion_notification_text, url, bluetooth))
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
    //  BLUETOOTH SPP SERVER (cho ứng dụng OpenMapWatch BB trên BlackBerry 9800)
    // =====================================================================

    private fun hasBluetoothConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startBluetoothServer() {
        synchronized(bluetoothLock) {
            if (bluetoothServerSocket != null) return
            if (!hasBluetoothConnectPermission()) {
                CompanionScreen.bluetoothState = CompanionBluetoothState.NO_PERMISSION
                CompanionScreen.bluetoothError = null
                return
            }
            val manager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = manager?.adapter
            if (adapter == null) {
                CompanionScreen.bluetoothState = CompanionBluetoothState.UNSUPPORTED
                CompanionScreen.bluetoothError = null
                return
            }
            CompanionScreen.bluetoothAdapterName = try {
                adapter.name
            } catch (e: SecurityException) {
                null
            }
            val enabled = try {
                adapter.isEnabled
            } catch (e: SecurityException) {
                CompanionScreen.bluetoothState = CompanionBluetoothState.NO_PERMISSION
                CompanionScreen.bluetoothError = e.message
                return
            }
            if (!enabled) {
                CompanionScreen.bluetoothState = CompanionBluetoothState.OFF
                CompanionScreen.bluetoothError = null
                return
            }
            val server = try {
                adapter.listenUsingRfcommWithServiceRecord(BLUETOOTH_SERVICE_NAME, SPP_UUID)
            } catch (e: SecurityException) {
                CompanionScreen.bluetoothState = CompanionBluetoothState.NO_PERMISSION
                CompanionScreen.bluetoothError = e.message
                return
            } catch (e: Exception) {
                CompanionScreen.bluetoothState = CompanionBluetoothState.ERROR
                CompanionScreen.bluetoothError = e.message ?: e.javaClass.simpleName
                return
            }
            bluetoothServerSocket = server
            CompanionScreen.bluetoothState = CompanionBluetoothState.LISTENING
            CompanionScreen.bluetoothClientName = null
            CompanionScreen.bluetoothError = null
            val thread = Thread({ bluetoothAcceptLoop(server) }, "companion-bt-accept")
            thread.isDaemon = true
            bluetoothThread = thread
            thread.start()
        }
    }

    private fun stopBluetoothServer() {
        synchronized(bluetoothLock) {
            val server = bluetoothServerSocket
            bluetoothServerSocket = null
            val client = bluetoothClientSocket
            bluetoothClientSocket = null
            bluetoothThread = null
            try {
                server?.close()
            } catch (e: Exception) {
                // Bỏ qua.
            }
            try {
                client?.close()
            } catch (e: Exception) {
                // Bỏ qua.
            }
            CompanionScreen.bluetoothState = CompanionBluetoothState.OFF
            CompanionScreen.bluetoothClientName = null
            CompanionScreen.bluetoothError = null
        }
    }

    private fun bluetoothAcceptLoop(server: BluetoothServerSocket) {
        try {
            while (true) {
                if (bluetoothServerSocket !== server) break
                val client = try {
                    server.accept()
                } catch (e: IOException) {
                    if (bluetoothServerSocket !== server) break
                    // Bluetooth có thể vừa bị tắt hoặc lỗi tạm thời.
                    val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                    val enabled = try {
                        adapter?.isEnabled == true
                    } catch (e2: SecurityException) {
                        false
                    }
                    if (!enabled) {
                        synchronized(bluetoothLock) {
                            if (bluetoothServerSocket === server) {
                                bluetoothServerSocket = null
                                try {
                                    server.close()
                                } catch (ignored: Exception) {
                                    // Bỏ qua.
                                }
                                CompanionScreen.bluetoothState = CompanionBluetoothState.OFF
                                CompanionScreen.bluetoothClientName = null
                            }
                        }
                        break
                    }
                    try {
                        Thread.sleep(500)
                    } catch (e2: InterruptedException) {
                        break
                    }
                    continue
                } catch (e: Exception) {
                    if (bluetoothServerSocket !== server) break
                    synchronized(bluetoothLock) {
                        if (bluetoothServerSocket === server) {
                            bluetoothServerSocket = null
                            try {
                                server.close()
                            } catch (ignored: Exception) {
                                // Bỏ qua.
                            }
                            CompanionScreen.bluetoothState = CompanionBluetoothState.ERROR
                            CompanionScreen.bluetoothError = e.message ?: e.javaClass.simpleName
                            CompanionScreen.bluetoothClientName = null
                        }
                    }
                    break
                }
                if (bluetoothServerSocket !== server) {
                    try {
                        client.close()
                    } catch (e: Exception) {
                        // Bỏ qua.
                    }
                    break
                }
                var accepted = false
                synchronized(bluetoothLock) {
                    if (bluetoothServerSocket === server) {
                        bluetoothClientSocket = client
                        CompanionScreen.bluetoothState = CompanionBluetoothState.CONNECTED
                        CompanionScreen.bluetoothClientName = try {
                            client.remoteDevice?.name
                        } catch (e: SecurityException) {
                            null
                        }
                        CompanionScreen.bluetoothError = null
                        accepted = true
                    }
                }
                if (!accepted) {
                    try {
                        client.close()
                    } catch (e: Exception) {
                        // Bỏ qua.
                    }
                    break
                }
                updateNotification()
                try {
                    handleBluetoothClient(client)
                } finally {
                    synchronized(bluetoothLock) {
                        if (bluetoothClientSocket === client) bluetoothClientSocket = null
                        try {
                            client.close()
                        } catch (e: Exception) {
                            // Bỏ qua.
                        }
                        if (bluetoothServerSocket === server) {
                            CompanionScreen.bluetoothState = CompanionBluetoothState.LISTENING
                            CompanionScreen.bluetoothClientName = null
                        }
                    }
                    updateNotification()
                }
            }
        } finally {
            synchronized(bluetoothLock) {
                if (bluetoothServerSocket === server) {
                    bluetoothServerSocket = null
                    try {
                        server.close()
                    } catch (e: Exception) {
                        // Bỏ qua.
                    }
                    if (CompanionScreen.bluetoothState != CompanionBluetoothState.OFF) {
                        CompanionScreen.bluetoothState = CompanionBluetoothState.ERROR
                        if (CompanionScreen.bluetoothError == null) {
                            CompanionScreen.bluetoothError = getString(R.string.companion_error_unknown)
                        }
                    }
                    CompanionScreen.bluetoothClientName = null
                }
            }
        }
    }

    private fun handleBluetoothClient(client: BluetoothSocket) {
        val socket = client
        val closed = AtomicBoolean(false)
        // BB không gửi dữ liệu ngược lại; đọc để phát hiện kết nối bị đóng.
        val monitor = Thread({
            try {
                val input = socket.inputStream
                while (input.read() != -1) {
                    // Bỏ qua byte nếu BB có gửi.
                }
            } catch (e: Exception) {
                // Kết nối đã đóng.
            } finally {
                closed.set(true)
                try {
                    socket.close()
                } catch (e: Exception) {
                    // Bỏ qua.
                }
            }
        }, "companion-bt-monitor")
        monitor.isDaemon = true
        monitor.start()
        try {
            val out = DataOutputStream(BufferedOutputStream(socket.outputStream, 16 * 1024))
            var lastVersion = Long.MIN_VALUE
            var lastJpegAt = Long.MIN_VALUE
            while (!closed.get()) {
                val snap = CompanionScreen.snapshot()
                if (snap.state.version != lastVersion || snap.jpegAt != lastJpegAt) {
                    // Gộp thay đổi HUD + ảnh đến gần nhau trong cùng một frame.
                    if (lastVersion != Long.MIN_VALUE) {
                        try {
                            Thread.sleep(60)
                        } catch (e: InterruptedException) {
                            break
                        }
                        if (closed.get()) break
                    }
                    val latest = CompanionScreen.snapshot()
                    writeBluetoothFrame(out, latest)
                    out.flush()
                    lastVersion = latest.state.version
                    lastJpegAt = latest.jpegAt
                } else {
                    try {
                        Thread.sleep(100)
                    } catch (e: InterruptedException) {
                        break
                    }
                }
            }
        } catch (e: Exception) {
            // BB ngắt kết nối hoặc socket bị đóng.
        } finally {
            closed.set(true)
            try {
                socket.close()
            } catch (e: Exception) {
                // Bỏ qua.
            }
        }
    }

    /**
     * Frame nhị phân gửi qua Bluetooth SPP (big-endian):
     * "OMW1" | int instructionLen | int detailLen | int footerLen | int jpegLen
     * | instruction UTF-8 | detail UTF-8 | footer UTF-8 | JPEG bytes.
     * jpegLen = 0 nghĩa là chưa có ảnh mới (BB giữ ảnh cũ nếu đã có).
     */
    private fun writeBluetoothFrame(out: DataOutputStream, snap: CompanionSnapshot) {
        val ins = utf8Limited(snap.state.instruction, MAX_BT_TEXT_BYTES)
        val det = utf8Limited(snap.state.detail, MAX_BT_TEXT_BYTES)
        val ftr = utf8Limited(snap.state.footer, MAX_BT_TEXT_BYTES)
        val jpeg = snap.jpeg?.takeIf { it.isNotEmpty() && it.size <= MAX_BT_JPEG_BYTES }
        val jpegLen = jpeg?.size ?: 0
        out.write(FRAME_MAGIC)
        out.writeInt(ins.size)
        out.writeInt(det.size)
        out.writeInt(ftr.size)
        out.writeInt(jpegLen)
        out.write(ins)
        out.write(det)
        out.write(ftr)
        if (jpeg != null) out.write(jpeg)
    }

    private fun utf8Limited(text: String, maxBytes: Int): ByteArray {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return bytes
        var end = maxBytes
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        return bytes.copyOf(end)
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
        const val ACTION_RETRY_BLUETOOTH = "com.tuyen36.openmapwatch.om.action.RETRY_COMPANION_BLUETOOTH"

        private const val CHANNEL_ID = "companion_screen"
        private const val NOTIFICATION_ID = 4201
        private const val MAX_HTTP_CLIENTS = 8

        private const val BLUETOOTH_SERVICE_NAME = "OpenMapWatch OM"
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val FRAME_MAGIC = "OMW1".toByteArray(Charsets.US_ASCII)
        private const val MAX_BT_TEXT_BYTES = 1024
        private const val MAX_BT_JPEG_BYTES = 512 * 1024
    }
}
