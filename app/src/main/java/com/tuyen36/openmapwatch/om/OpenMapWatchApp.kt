package com.tuyen36.openmapwatch.om

import android.app.Application
import app.organicmaps.sdk.MapsReadiness
import app.organicmaps.sdk.OrganicMaps
import java.io.IOException

/** Process-wide owner of the Organic Maps SDK instance. */
class OpenMapWatchApp : Application() {
    lateinit var organicMaps: OrganicMaps
        private set

    val mapsReadiness: MapsReadiness
        get() = organicMaps.mapsReadiness

    override fun onCreate() {
        super.onCreate()
        ThemeSettings.applySavedAppTheme(this)
        organicMaps = OrganicMaps(
            this,
            "openmapwatch",
            BuildConfig.APPLICATION_ID,
            BuildConfig.VERSION_CODE,
            BuildConfig.VERSION_NAME,
        )
    }

    /**
     * Khởi tạo framework native và bắt đầu nạp bản đồ (bất đồng bộ trên main thread).
     * Gọi lặp lại an toàn: SDK dùng chung một lần nạp bản đồ.
     * Sau khi gọi, chờ [mapsReadiness] sẵn sàng rồi mới dùng MapView / tìm kiếm / chỉ đường.
     */
    @Throws(IOException::class)
    fun initialize() {
        organicMaps.init()
    }
}
