package com.miaospring.taseo

import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

/** Only the main Paseo page can offer a Blob. Android's picker owns the destination. */
internal class BlobDownloads(
    private val scope: CoroutineScope,
    private val choose: suspend (Intent) -> Uri?,
    private val notice: (Int) -> Unit
) {
    private val origin = RuntimeConfig.UI_ORIGIN_URL.removeSuffix("/")
    private var pending: Channel<ByteArray>? = null

    fun attach(view: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            view.setDownloadListener { _, _, _, _, _ -> notice(R.string.download_update_webview) }
            return
        }
        val origins = setOf(origin)
        WebViewCompat.addWebMessageListener(view, "taseoSave", origins) { _, message, source, main, reply ->
            if (!main || source.toString().trimEnd('/') != origin) return@addWebMessageListener
            if (message.type == WebMessageCompat.TYPE_ARRAY_BUFFER) {
                val stream = pending ?: return@addWebMessageListener
                if (!stream.trySend(message.arrayBuffer).isSuccess) stream.close(IOException())
            } else when (val text = message.data) {
                "busy" -> notice(R.string.download_busy)
                "error" -> if (pending == null) notice(R.string.download_failed) else reset()
                else -> save(view, reply, text.orEmpty())
            }
        }
        WebViewCompat.addDocumentStartJavaScript(view, SCRIPT, origins)
    }

    fun reset() {
        pending?.close(IOException("Page closed"))
    }

    private fun save(view: WebView, reply: JavaScriptReplyProxy, header: String) {
        if (pending != null) {
            notice(R.string.download_busy)
            reply.postMessage("stop")
            return
        }
        val stream = Channel<ByteArray>(1)
        pending = stream
        scope.launch {
            try {
                val meta = JSONObject(header)
                val name = meta.getString("name").substringAfterLast('/').substringAfterLast('\\')
                    .filterNot { it.isISOControl() }.takeUnless { it.isBlank() || it == "." || it == ".." } ?: "download"
                val size = meta.getLong("size")
                require(size >= 0)
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = meta.optString("type").substringBefore(';').ifBlank { "application/octet-stream" }
                    putExtra(Intent.EXTRA_TITLE, name)
                }
                val uri = choose(intent) ?: return@launch
                val resolver = view.context.contentResolver
                withContext(Dispatchers.IO) {
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { output ->
                        var remaining = size
                        while (remaining > 0) {
                            // Backpressure: only request more after the previous write completed.
                            withContext(Dispatchers.Main) { reply.postMessage("next") }
                            val bytes = stream.receive()
                            check(bytes.isNotEmpty() && bytes.size <= remaining)
                            output.write(bytes)
                            remaining -= bytes.size
                        }
                    }
                }
                notice(R.string.download_saved)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice(R.string.download_failed)
            } finally {
                pending = null
                stream.cancel()
                reply.postMessage("stop")
            }
        }
    }

    private companion object {
        const val SCRIPT = """
            (() => {
              if (window !== top) return;
              const port = window.taseoSave;
              let busy = false;
              function send(value) {
                return new Promise(resolve => {
                  port.onmessage = e => resolve(e.data);
                  port.postMessage(value);
                });
              }
              document.addEventListener('click', async event => {
                const link = event.target.closest?.('a[download]');
                if (!link || event.defaultPrevented || !link.href.startsWith('blob:' + location.origin + '/')) return;
                event.preventDefault();
                if (busy) return port.postMessage('busy');
                busy = true;
                let reader;
                try {
                  const name = link.download;
                  const response = await fetch(link.href);
                  if (!response.ok) throw Error();
                  const file = await response.blob();
                  reader = file.stream().getReader();
                  let command = await send(JSON.stringify({name, type: file.type, size: file.size}));
                  while (command === 'next') {
                    const {done, value} = await reader.read();
                    if (done) throw Error();
                    command = await send(value.byteLength === value.buffer.byteLength ? value.buffer : value.slice().buffer);
                  }
                } catch {
                  port.postMessage('error');
                } finally {
                  reader?.cancel();
                  port.onmessage = null;
                  busy = false;
                }
              }, true);
            })();
        """
    }
}
