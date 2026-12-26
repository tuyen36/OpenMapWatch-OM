package com.tuyen36.openmapwatch.om

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.organicmaps.sdk.routing.RoutingController

/**
 * Foreground service (location) giữ tiến trình và CPU thức khi dẫn đường ở nền hoặc màn hình tắt.
 *
 * - PARTIAL_WAKE_LOCK để bộ định vị, xử lý lộ trình và TTS vẫn chạy sau khi màn hình tắt.
 * - Thông báo thường trực hiển thị hướng dẫn sắp tới + nút **Kết thúc** (hủy lộ trình ngay cả khi app ở nền).
 * - MainActivity vẫn là nơi xử lý cập nhật GPS/TTS (RoutingController chỉ có một Container); service giữ
 *   tiến trình sống và cập nhật nội dung thông báo qua [updateStatus].
 */
class NavigationService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotificationKey: String? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopNavigationFromNotification()
            return START_NOT_STICKY
        }
        acquireWakeLock()
        lastNotificationKey = null
        // Hiển thị foreground ngay để không bị timeout khi được khởi động bằng startForegroundService.
        return try {
            startForegroundCompat(buildNotification())
            running = true
            START_NOT_STICKY
        } catch (e: Exception) {
            // Ví dụ Android 14+ từ chối FGS location nếu quyền vị trí vừa bị thu hồi: dừng sạch,
            // MainActivity sẽ tự bật lại FLAG_KEEP_SCREEN_ON làm phương án dự phòng.
            Log.e(TAG, "Cannot start navigation foreground service", e)
            running = false
            stopSelf(startId)
            START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        instance = null
        running = false
        releaseWakeLock()
        latestInstruction = ""
        latestDistance = ""
        latestSummary = ""
        lastNotificationKey = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Hủy lộ trình khi người dùng bấm nút Kết thúc trên thanh thông báo. */
    private fun stopNavigationFromNotification() {
        try {
            val routing = RoutingController.get()
            // cancel() sẽ gọi lại MainActivity.onNavigationCancelled -> dọn UI, dừng TTS và service.
            if (routing.isNavigating || routing.isPlanning) routing.cancel()
        } catch (e: Exception) {
            Log.w(TAG, "Cannot cancel navigation from notification", e)
        } finally {
            stopSelf()
        }
    }

    private fun refreshNotification() {
        if (instance !== this || !running) return
        val key = latestDistance + "|" + latestInstruction + "|" + latestSummary
        if (key == lastNotificationKey) return
        lastNotificationKey = key
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            Log.w(TAG, "Cannot update navigation notification", e)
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
            Intent(this, NavigationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_directions)
            .setContentTitle(getString(R.string.nav_notification_title))
            .setContentText(buildContentText())
            .setStyle(NotificationCompat.BigTextStyle().bigText(buildBigText()))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.nav_notification_stop), stopIntent)
            .build()
    }

    private fun validPart(value: String): String? =
        value.trim().takeUnless { it.isEmpty() || it == "…" || it == "..." }

    private fun buildContentText(): String {
        val parts = listOfNotNull(validPart(latestDistance), validPart(latestInstruction))
        return parts.joinToString(" • ").ifBlank { getString(R.string.nav_notification_waiting) }
    }

    private fun buildBigText(): String {
        val lines = ArrayList<String>()
        lines.add(validPart(latestInstruction) ?: getString(R.string.nav_notification_waiting))
        validPart(latestSummary)?.let { lines.add(it) }
        return lines.joinToString("\n")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.nav_notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                )
                channel.description = getString(R.string.nav_notification_channel_desc)
                channel.setShowBadge(false)
                channel.enableVibration(false)
                channel.setSound(null, null)
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        val lock = wakeLock ?: run {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
            }.also { wakeLock = it }
        }
        if (lock.isHeld) return
        try {
            // Giữ CPU thức để GPS + xử lý lộ trình + TTS chạy khi màn hình tắt; nhả trong onDestroy.
            lock.acquire()
        } catch (e: Exception) {
            Log.w(TAG, "Cannot acquire navigation wake lock", e)
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        try {
            if (lock.isHeld) lock.release()
        } catch (e: Exception) {
            Log.w(TAG, "Cannot release navigation wake lock", e)
        }
        wakeLock = null
    }

    companion object {
        private const val TAG = "NavigationService"
        private const val CHANNEL_ID = "openmapwatch_navigation"
        private const val NOTIFICATION_ID = 4102
        private const val WAKE_LOCK_TAG = "openmapwatch:navigation"
        const val ACTION_STOP = "com.tuyen36.openmapwatch.om.action.STOP_NAVIGATION"

        /** Service đang chạy foreground (đã gọi startForeground). */
        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        private var instance: NavigationService? = null

        @Volatile
        private var latestInstruction: String = ""

        @Volatile
        private var latestDistance: String = ""

        @Volatile
        private var latestSummary: String = ""

        /** Cập nhật nội dung thông báo dẫn đường (an toàn khi service chưa chạy: chỉ lưu lại). */
        fun updateStatus(instruction: String, distance: String, summary: String) {
            latestInstruction = instruction
            latestDistance = distance
            latestSummary = summary
            instance?.refreshNotification()
        }

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, NavigationService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NavigationService::class.java))
        }
    }
}
