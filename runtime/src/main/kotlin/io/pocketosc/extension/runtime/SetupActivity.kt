package io.pocketosc.extension.runtime

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.*

/** A small native settings surface that also works in headset windows and without Play Services. */
abstract class SetupActivity : Activity() {
    protected val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    protected lateinit var panel: LinearLayout
    protected fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(28))
        }
        val scroll = ScrollView(this)
        val width = minOf(resources.displayMetrics.widthPixels, dp(640))
        scroll.addView(panel, FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener { view, insets ->
                val edges = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.ime())
                view.setPadding(edges.left, edges.top, edges.right, edges.bottom)
                insets
            }
        }
        setContentView(scroll)
        label(applicationInfo.loadLabel(packageManager), 25f)
    }

    protected fun label(value: CharSequence, size: Float = 16f) = TextView(this).also {
        it.textSize = size
        it.text = value
        it.setPadding(0, dp(6), 0, dp(12))
        panel.addView(it)
    }

    protected fun action(title: Int, click: () -> Unit) = Button(this).also {
        it.setText(title)
        it.isAllCaps = false
        it.minHeight = dp(56)
        it.setOnClickListener { click() }
        panel.addView(it)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
