package com.warden.blocker.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.warden.blocker.R
import com.warden.blocker.accessibility.WindowControls.Box

/**
 * Covers a blocked app's pop-up / split window with Warden+'s own window, exactly over its
 * bounds (issue #3, third report: on Samsung a pop-up floats above the block screen and Home).
 *
 * The cover is an accessibility overlay (`TYPE_ACCESSIBILITY_OVERLAY`): only an accessibility
 * service may add one, it needs no extra permission, and it lies above every app window —
 * Samsung pop-ups and the desktop-mode caption included. It takes every touch inside the
 * window's bounds and none outside, so the other apps on screen stay usable. It offers
 * "Close window" ([onClose]) and, for an app with a mindful pause, the pause screen ([onPause]).
 *
 * Main thread only.
 */
class WindowCover(
    private val service: AccessibilityService,
    private val onClose: (String) -> Unit,
    private val onPause: (String) -> Unit,
) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val views = ArrayList<View>()
    private var shownPkg: String? = null
    private var shownPause = false

    val isShowing: Boolean get() = views.isNotEmpty()

    /** Cover [boxes] for [pkg] ([label] is its name); empty [boxes] removes the cover. */
    fun show(pkg: String?, boxes: List<Box>, label: String, pause: Boolean) {
        if (pkg == null || boxes.isEmpty()) {
            hide()
            return
        }
        if (pkg != shownPkg || pause != shownPause || boxes.size != views.size) {
            hide()
            shownPkg = pkg
            shownPause = pause
            for (box in boxes) {
                val view = build(pkg, label, pause)
                if (runCatching { wm.addView(view, params(box)) }.isSuccess) views += view
            }
            return
        }
        // Same app, same windows: just follow them (moved, resized).
        boxes.forEachIndexed { i, box ->
            val view = views[i]
            val p = view.layoutParams as? WindowManager.LayoutParams ?: return@forEachIndexed
            val next = params(box)
            if (p.x != next.x || p.y != next.y || p.width != next.width || p.height != next.height) {
                runCatching { wm.updateViewLayout(view, next) }
            }
        }
    }

    fun hide() {
        for (v in views) runCatching { wm.removeViewImmediate(v) }
        views.clear()
        shownPkg = null
    }

    private fun params(box: Box): WindowManager.LayoutParams {
        val whole = box == WindowShield.WHOLE_SCREEN || box.right <= box.left || box.bottom <= box.top
        return WindowManager.LayoutParams(
            if (whole) WindowManager.LayoutParams.MATCH_PARENT else box.right - box.left,
            if (whole) WindowManager.LayoutParams.MATCH_PARENT else box.bottom - box.top,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // Never takes key focus (Back, the keyboard stay with the apps); touches outside pass.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (whole) 0 else box.left
            y = if (whole) 0 else box.top
            title = "Warden+ window cover"
            // Screen coordinates, as Android reports the window's bounds: no inset shifting.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /** Same calm look as the block screen: theme background, shield in the primary colour. */
    private fun build(pkg: String, label: String, pause: Boolean): View {
        val night = (service.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val surface = if (night) 0xFF131318.toInt() else 0xFFFBF8FF.toInt()
        val onBackground = if (night) 0xFFE4E1E9.toInt() else 0xFF1B1B21.toInt()
        val muted = if (night) 0xFFC6C5D0.toInt() else 0xFF46464F.toInt()
        val primary = if (night) 0xFF9AA3F5.toInt() else 0xFF4F5BD5.toInt()
        val onPrimary = if (night) 0xFF1B2178.toInt() else 0xFFFFFFFF.toInt()

        val column = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        column.addView(ImageView(service).apply {
            setImageResource(R.drawable.ic_shield_tile)
            setColorFilter(primary)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        column.addView(text("$label is blocked", 18f, onBackground, bold = true), wrap(top = 12))
        column.addView(text("Warden+ covers this window while it is blocked.", 14f, muted), wrap(top = 4))
        column.addView(TextView(service).apply {
            text = "Close window"
            setTextColor(onPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(20), dp(8), dp(20), dp(8))
            background = GradientDrawable().apply { setColor(primary); cornerRadius = dp(20).toFloat() }
            isClickable = true
            setOnClickListener { onClose(pkg) }
        }, wrap(top = 16))
        if (pause) {
            column.addView(TextView(service).apply {
                text = "Take a pause first"
                setTextColor(primary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                minHeight = dp(40)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                isClickable = true
                setOnClickListener { onPause(pkg) }
            }, wrap(top = 4))
        }
        return FrameLayout(service).apply {
            setBackgroundColor(surface)
            // Takes every touch inside the window's bounds: nothing reaches the blocked app.
            isClickable = true
            isFocusable = false
            contentDescription = "$label is blocked by Warden+"
            addView(column, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER,
            ))
        }
    }

    private fun text(value: String, sp: Float, color: Int, bold: Boolean = false) = TextView(service).apply {
        text = value
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun wrap(top: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).toInt()
}
