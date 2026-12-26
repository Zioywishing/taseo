package com.miaospring.taseo

import android.os.Bundle
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity

/** Handoff reparents the existing view, preserving its history and state. */
class PageActivity : AppCompatActivity() {
    private var page: PageWindow? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = PageWindow.windows[intent.getStringExtra("windowId")]
        if (target == null || target.activity != null) return finish()
        page = target
        target.activity = this
        target.taken()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(Button(this).apply {
            setText(R.string.mcp_return)
            setOnClickListener { finish() }
        })
        val container = FrameLayout(this)
        body.addView(container, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(body)
        target.move(container)
    }

    override fun onDestroy() {
        page?.takeIf { it.activity === this }?.giveBack()
        super.onDestroy()
    }
}
