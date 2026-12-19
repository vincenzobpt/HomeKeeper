package app.homekeeper

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.graphics.Point
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A round button floating over every screen: the way out of paper mode, whose Home and quick
 * panel hold no third-party switch. Drag to move it, tap to run [onTap]. An accessibility
 * overlay, so it needs no permission beyond the service. Main thread only.
 */
class Bubble(private val service: AccessibilityService, private val onTap: () -> Unit) {

    private val windows = service.getSystemService(WindowManager::class.java)
    private var view: View? = null

    // Where it was last left; kept while the service lives.
    private val place = Point(dp(12), dp(320))

    fun show(shown: Boolean) {
        if (shown == (view != null)) return
        val old = view
        if (old != null) {
            windows.removeView(old)
            view = null
            return
        }
        val params = WindowManager.LayoutParams(
            dp(SIZE_DP),
            dp(SIZE_DP),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = place.x
            y = place.y
        }
        view = ImageView(service).apply {
            setImageResource(R.drawable.ic_bubble)
            contentDescription = service.getString(R.string.bubble_description)
            setOnClickListener { onTap() }
            drag(this, params)
            windows.addView(this, params)
        }
    }

    private fun drag(target: View, params: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var moved = false
        target.setOnTouchListener { v, event ->
            val dx = event.rawX - downX
            val dy = event.rawY - downY
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    moved = moved || abs(dx) > slop || abs(dy) > slop
                    if (moved) {
                        // Measured from the right edge, as the gravity has it.
                        params.x = place.x - dx.roundToInt()
                        params.y = place.y + dy.roundToInt()
                        windows.updateViewLayout(v, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (moved) place.set(params.x, params.y) else v.performClick()
            }
            true
        }
    }

    private fun dp(value: Int) = (value * service.resources.displayMetrics.density).roundToInt()

    private companion object {
        const val SIZE_DP = 56
    }
}
