package com.miaospring.taseo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.File

/** Exercise the real Android WebView and bridge, substituting a private file for the picker. */
internal suspend fun checkDownloads(context: Context) = withContext(Dispatchers.Main) {
    check(context.packageName == "com.miaospring.taseo.accesslab")
    val dest = File(context.cacheDir, "download-test")
    val requests = Channel<Intent>(Channel.UNLIMITED)
    val notices = Channel<Int>(Channel.UNLIMITED)
    val view = WebView(context)
    view.settings.javaScriptEnabled = true
    val bridge = BlobDownloads(this, choose = {
        requests.send(it)
        if (it.getStringExtra(Intent.EXTRA_TITLE) == "cancel.md") null else Uri.fromFile(dest)
    }, notice = { notices.trySend(it) })
    bridge.attach(view)
    suspend fun load(origin: String) {
        val ready = CompletableDeferred<Unit>()
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) { ready.complete(Unit) }
        }
        view.loadDataWithBaseURL(origin, "<body></body>", "text/html", "utf-8", null)
        ready.await()
    }
    suspend fun js(code: String): String {
        val result = CompletableDeferred<String>()
        view.evaluateJavascript(code) { result.complete(it) }
        return result.await()
    }
    suspend fun download(name: String, content: String, mime: String = "text/markdown") {
        js("""(() => {
          const url = URL.createObjectURL(new Blob([$content], {type:'$mime'}));
          const a = document.createElement('a');
          a.href = url; a.download = '$name'; a.rel = 'noopener';
          document.body.appendChild(a); a.click(); a.remove();
          setTimeout(() => URL.revokeObjectURL(url), 60000);
        })()""")
        val request = requests.receive()
        check(request.action == Intent.ACTION_CREATE_DOCUMENT)
        check(request.getStringExtra(Intent.EXTRA_TITLE) == name && request.type == mime)
        if (name != "cancel.md") check(notices.receive() == R.string.download_saved)
        delay(100)
    }
    try {
        withTimeout(45000) {
            load("http://127.0.0.1:6799/")
            check(js("typeof window.taseoSave") == "\"undefined\"")
            load(RuntimeConfig.UI_ORIGIN_URL)
            check(js("typeof window.taseoSave") == "\"object\"")
            download("cancel.md", "'discard'")
            check(!dest.exists())
            download("说明 ①.md", "'# 示例\\nHello 🌱'")
            check(dest.readText() == "# 示例\nHello 🌱")
            download("empty.md", "''")
            check(dest.length() == 0L)
            val size = 20 * 1024 * 1024 + 7
            download("binary.bin", "new Uint8Array($size).map((_,i) => i % 251)", "application/octet-stream")
            withContext(Dispatchers.IO) {
                check(dest.length() == size.toLong())
                dest.inputStream().buffered().use { input ->
                    repeat(size) { check(input.read() == it % 251) }
                }
            }
        }
    } finally {
        bridge.reset()
        view.destroy()
        dest.delete()
    }
}
