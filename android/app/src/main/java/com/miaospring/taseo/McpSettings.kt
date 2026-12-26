package com.miaospring.taseo

import android.graphics.Color
import android.graphics.Typeface
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

internal object McpSettings {
    fun show(activity: AppCompatActivity, envId: String) = with(activity) {
        val env = EnvironmentStore.getEnv(this, envId) ?: return@with
        val settings = env.mcp
        val pad = (20 * resources.displayMetrics.density).toInt()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        fun label(text: String, heading: Boolean = false) = TextView(activity).apply {
            this.text = text
            textSize = if (heading) 16f else 13f
            if (heading) typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(if (heading) "#FBBF24" else "#CBD5E1"))
            setPadding(0, pad / 2, 0, pad / 3)
        }
        fun toggle(id: Int, checked: Boolean) = SwitchCompat(activity).apply {
            text = getString(id)
            textSize = 15f
            switchPadding = pad / 2
            minHeight = pad * 5 / 2
            setTextColor(Color.WHITE)
            isChecked = checked
            body.addView(this)
        }

        body.addView(label(env.name, true))
        body.addView(label(getString(R.string.mcp_enable)))
        val levels = listOf("off", "read", "write")
        val base = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            for (title in listOf(R.string.mcp_off, R.string.mcp_read, R.string.mcp_write)) {
                addView(RadioButton(activity).apply {
                    id = title
                    setText(title)
                    setTextColor(Color.WHITE)
                })
            }
            check(getChildAt(levels.indexOf(settings.base)).id)
        }
        body.addView(base)
        val webview = toggle(R.string.mcp_webview, settings.webview)
        webview.isEnabled = android.os.Build.VERSION.SDK_INT >= 28
        body.addView(label(getString(R.string.mcp_hint)))
        val running = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(running)
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(R.string.mcp_title)
            .setView(ScrollView(this).apply { addView(body) })
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val level = levels[base.indexOfChild(base.findViewById(base.checkedRadioButtonId))]
                EnvironmentStore.updateEnv(activity, envId) {
                    it.copy(mcp = it.mcp.copy(base = level, webview = webview.isChecked))
                }
                DaemonService.getRunning(envId)?.let { inst ->
                    if (runCatching { McpHost.sync(activity, inst.config, inst.runId) }.isFailure) {
                        Toast.makeText(activity, R.string.mcp_sync_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }.show()

        if (activity is MainActivity && settings.webview) lifecycleScope.launch {
            var last = ""
            while (dialog.isShowing) {
                val rows = McpHost.pages.visible(envId)
                if (last != rows.toString()) {
                    last = rows.toString()
                    running.removeAllViews()
                    for (item in rows) {
                        val page = item.optString("targetHint", "WebView")
                        running.addView(Button(activity).apply {
                            text = activity.getString(R.string.mcp_window, item.getString("sessionId").take(8), page)
                            isEnabled = item.optString("state") == "background"
                            isAllCaps = false
                            setOnClickListener { McpHost.pages.take(activity, item.getString("windowId")) }
                        })
                    }
                }
                kotlinx.coroutines.delay(1000)
            }
        }
    }
}
