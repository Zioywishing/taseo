package com.miaospring.taseo

import android.app.Presentation
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.WindowManager
import android.widget.FrameLayout

/** Off-screen rendering target. Drain frames without retaining, copying or inspecting them. */
internal class OffscreenDisplay(ctx: Context) {
    private val reader = ImageReader.newInstance(824, 1664, PixelFormat.RGBA_8888, 3)
    private val display = try {
        checkNotNull(ctx.getSystemService(DisplayManager::class.java).createVirtualDisplay(
            "Taseo", reader.width, reader.height, 320, reader.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
        ))
    } catch (e: Exception) { reader.close(); throw e }
    private val panel = Presentation(ctx, display.display, android.R.style.Theme_Material_Light_NoActionBar_Fullscreen)
    private val worker = HandlerThread("TaseoFrames").apply { start() }
    private val window = checkNotNull(panel.window)
    val root = FrameLayout(panel.context)

    init {
        try {
            reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(worker.looper))
            panel.setContentView(root)
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            panel.show()
            window.setLayout(-1, -1)
        } catch (e: Exception) { close(); throw e }
    }

    fun close() {
        runCatching { panel.dismiss() }
        display.release()
        reader.setOnImageAvailableListener(null, null)
        Handler(worker.looper).post { reader.close() }
        worker.quitSafely()
    }
}
