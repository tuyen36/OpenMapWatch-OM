package com.tuyen36.openmapwatch.om

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate

/**
 * Chế độ sáng/tối thủ công của ứng dụng.
 *
 * Khi chưa có lựa chọn thủ công (lần đầu cài đặt), app theo chế độ của hệ thống.
 * Sau khi người dùng bấm nút sáng/tối, lựa chọn được lưu lại và áp dụng cho cả giao diện
 * lẫn style bản đồ ở những lần mở sau.
 */
object ThemeSettings {
    private const val PREFS_NAME = "openmapwatch_theme"
    private const val KEY_MANUAL_DARK = "manual_dark"

    /** Trả về null nếu người dùng chưa từng chọn thủ công (đang theo hệ thống). */
    fun savedDarkMode(context: Context): Boolean? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_MANUAL_DARK)) return null
        return prefs.getBoolean(KEY_MANUAL_DARK, false)
    }

    fun isDarkMode(context: Context, configuration: Configuration = context.resources.configuration): Boolean {
        savedDarkMode(context)?.let { return it }
        return (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    fun saveDarkMode(context: Context, dark: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MANUAL_DARK, dark)
            .apply()
    }

    /** Áp dụng lựa chọn đã lưu khi tiến trình khởi động (nếu có). */
    fun applySavedAppTheme(context: Context) {
        val dark = savedDarkMode(context) ?: return
        AppCompatDelegate.setDefaultNightMode(
            if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                if (dark) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO,
            )
        }
    }
}
