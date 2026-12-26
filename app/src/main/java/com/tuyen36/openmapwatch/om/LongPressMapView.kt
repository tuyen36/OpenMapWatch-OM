package com.tuyen36.openmapwatch.om

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import app.organicmaps.sdk.MapView as OMMapView

/**
 * MapView của Organic Maps SDK có thêm phát hiện nhấn giữ.
 *
 * Native chỉ báo "long tap" để đổi chế độ toàn màn hình chứ không mở thông tin địa điểm.
 * Vì vậy khi người dùng giữ một điểm:
 *  - gửi ACTION_CANCEL cho native để hủy cử chỉ đang chờ (trước ngưỡng long-tap 500ms của native),
 *  - nuốt toàn bộ sự kiện còn lại của lần chạm đó,
 *  - báo toạ độ màn hình lên Activity để Activity gọi Map.onClick(x, y) lấy thông tin địa điểm.
 */
class LongPressMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : OMMapView(context, attrs, defStyleAttr) {

    /** Gọi khi người dùng nhấn giữ đủ lâu; tham số là toạ độ (x, y) trong MapView. */
    var onMapLongPress: ((x: Float, y: Float) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    // Native coi > 500ms là long tap; bắt sớm hơn để kịp hủy cử chỉ native và mở menu của app.
    private val longPressTimeoutMs = minOf(ViewConfiguration.getLongPressTimeout().toLong(), 400L)

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var tracking = false
    private var longPressFired = false

    private val longPressRunnable: Runnable = Runnable {
        if (!tracking || longPressFired) return@Runnable
        longPressFired = true
        handler.removeCallbacks(longPressRunnable)
        // Hủy trạng thái chạm trong native trước khi gửi cú click tổng hợp.
        val cancel = MotionEvent.obtain(
            downTime,
            SystemClock.uptimeMillis(),
            MotionEvent.ACTION_CANCEL,
            downX,
            downY,
            0,
        )
        try {
            super.onTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
        onMapLongPress?.invoke(downX, downY)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                handler.removeCallbacks(longPressRunnable)
                downX = event.x
                downY = event.y
                downTime = event.downTime
                tracking = true
                longPressFired = false
                handler.postDelayed(longPressRunnable, longPressTimeoutMs)
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (longPressFired) return true
                cancelPending()
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_MOVE -> {
                if (longPressFired) return true
                if (tracking) {
                    if (event.pointerCount > 1) {
                        cancelPending()
                    } else {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        if (dx * dx + dy * dy > touchSlop * touchSlop) cancelPending()
                    }
                }
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_UP -> {
                if (longPressFired) {
                    longPressFired = false
                    tracking = false
                    handler.removeCallbacks(longPressRunnable)
                    // Nuốt UP thật để native không nhận thêm cú chạm thứ hai.
                    return true
                }
                cancelPending()
                return super.onTouchEvent(event)
            }

            MotionEvent.ACTION_CANCEL -> {
                val fired = longPressFired
                cancelPending()
                longPressFired = false
                if (fired) return true
                return super.onTouchEvent(event)
            }

            else -> {
                if (longPressFired) return true
                if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) cancelPending()
                return super.onTouchEvent(event)
            }
        }
    }

    private fun cancelPending() {
        tracking = false
        handler.removeCallbacks(longPressRunnable)
    }

    override fun onDetachedFromWindow() {
        cancelPending()
        longPressFired = false
        super.onDetachedFromWindow()
    }
}
