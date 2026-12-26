package com.miaospring.taseo

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "TaseoMainActivity"
    }

    private lateinit var rootLayout: FrameLayout
    private lateinit var webView: WebView
    private lateinit var loadingContainer: LinearLayout
    private lateinit var envSubtitleText: TextView
    private lateinit var titleText: TextView
    private lateinit var detailText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var errorButtonBar: LinearLayout
    private lateinit var retryOrStartBtn: Button
    private lateinit var resetBtn: Button
    private lateinit var envManager: EnvManagerController

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var lastLoadedHostSignature: String = ""
    private var lastPausedAtMs: Long = 0L
    private var lastBackPressAtMs: Long = 0L
    private var pendingAllFilesCallback: ((Boolean) -> Unit)? = null

    private var saveDestination: CompletableDeferred<Uri?>? = null
    private val saveLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        saveDestination?.complete(if (result.resultCode == Activity.RESULT_OK) result.data?.data else null)
    }
    private val downloads by lazy {
        BlobDownloads(lifecycleScope, choose = { intent ->
            val destination = CompletableDeferred<Uri?>()
            saveDestination = destination
            try {
                saveLauncher.launch(intent)
                destination.await()
            } finally {
                saveDestination = null
            }
        }, notice = { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() })
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback ?: return@registerForActivityResult
        filePathCallback = null
        val uris = if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val data = result.data!!
            val clip = data.clipData
            when {
                clip != null && clip.itemCount > 0 -> {
                    Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                }
                data.data != null -> arrayOf(data.data!!)
                else -> null
            }
        } else {
            null
        }
        callback.onReceiveValue(uris)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional: ForegroundService works either way */ }

    private val allFilesPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val cb = pendingAllFilesCallback
        pendingAllFilesCallback = null
        cb?.invoke(EnvironmentStore.hasAllFilesAccess())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EnvironmentStore.ensureLoaded(this)

        envManager = EnvManagerController(
            activity = this,
            onRequestAllFilesPermission = { cb -> launchAllFilesPermissionRequest(cb) },
            onEnterEnv = { envId -> enterRunningEnv(envId) },
            onStartEnv = { envId, makePrimary -> startEnvFromUi(envId, makePrimary) },
            onRestartEnv = { envId -> restartEnvFromUi(envId) },
            onStopEnv = { envId -> stopEnvFromUi(envId) },
            onResetEnv = { envId -> resetAndStartEnv(envId) }
        )

        buildUi()
        WebView.setWebContentsDebuggingEnabled(false)
        configureWebView()
        setupBackNavigation()
        requestNotificationPermissionIfNeeded()
        registerPluginUiActions()
        observeRuntimeStates()
        startPrimaryIfDesired()
    }

    override fun onDestroy() {
        DaemonService.setUiActionHandler(null)
        envManager.dismiss()
        super.onDestroy()
    }

    private fun launchAllFilesPermissionRequest(onResult: (Boolean) -> Unit) {
        if (EnvironmentStore.hasAllFilesAccess()) {
            onResult(true)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onResult(false)
            return
        }
        pendingAllFilesCallback = onResult
        val appIntent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching {
            allFilesPermissionLauncher.launch(appIntent)
        }.onFailure {
            runCatching {
                allFilesPermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }.onFailure {
                pendingAllFilesCallback = null
                onResult(false)
            }
        }
    }

    private fun registerPluginUiActions() {
        DaemonService.setUiActionHandler { envId, action ->
            runOnUiThread {
                when (action) {
                    "open_env_manager" -> envManager.show()
                    "open_mcp_settings" -> McpSettings.show(this, envId)
                    "open_storage_settings" -> envManager.show(focusConfigEnvId = envId)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Always pair WebView onResume/onPause unconditionally (do NOT gate on visibility and
        // do NOT call global pauseTimers(), which stops Paseo's 10s WS ping and triggers 45s lease drop).
        webView.onResume()
    }

    override fun onPause() {
        lastPausedAtMs = System.currentTimeMillis()
        McpHost.pages.background(this)
        super.onPause()
    }

    override fun onStop() {
        webView.onPause()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        McpHost.pages.foreground(this)
        val pausedDurationMs = if (lastPausedAtMs > 0L) System.currentTimeMillis() - lastPausedAtMs else 0L

        // Respect explicit user Stop (desiredRunning == false)! Never auto-restart stopped envs.
        lifecycleScope.launch {
            val primary = EnvironmentStore.getPrimaryEnv(this@MainActivity)
            if (!primary.desiredRunning) return@launch
            val boot = BootstrapManager.getState(primary.id)
            if (boot.isRunning || boot.errorMessage != null) return@launch

            val healthy = withContext(Dispatchers.IO) {
                DaemonService.isEnvRunningAndHealthy(primary.id)
            }
            if (!healthy) {
                val latestPrimary = EnvironmentStore.getPrimaryEnv(this@MainActivity)
                val latestBoot = BootstrapManager.getState(latestPrimary.id)
                if (latestPrimary.desiredRunning && !latestBoot.isRunning && latestBoot.errorMessage == null) {
                    startEnvFromUi(latestPrimary.id, makePrimary = true)
                }
            } else {
                DaemonService.touchActivity(primary.id)
                if (webView.visibility == View.VISIBLE && pausedDurationMs > 2_500L) {
                    webView.evaluateJavascript(
                        "(function(){try{window.dispatchEvent(new Event('online'));}catch(e){}})();",
                        null
                    )
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun buildUi() {
        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#070709"))
            fitsSystemWindows = true
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#070709"))
            visibility = View.GONE
        }
        rootLayout.addView(webView)

        loadingContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            setBackgroundColor(Color.parseColor("#070709"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top Brand Row + Always-Reachable Environments Manager Button
        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brandIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_taseo_mark)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                marginEnd = dp(12)
            }
        }
        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val brand = TextView(this).apply {
            text = getString(R.string.app_name)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.DEFAULT_BOLD
        }
        envSubtitleText = TextView(this).apply {
            setTextColor(Color.parseColor("#F59E0B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        brandCol.addView(brand)
        brandCol.addView(envSubtitleText)

        fun pillDrawable(fillHex: String, strokeHex: String? = null): GradientDrawable =
            GradientDrawable().apply {
                setColor(Color.parseColor(fillHex))
                cornerRadius = dp(10).toFloat()
                if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
            }

        val envMgrBtn = Button(this).apply {
            text = getString(R.string.btn_manage_envs)
            isAllCaps = false
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            background = pillDrawable("#1F2937", "#374151")
            setPadding(dp(14), dp(8), dp(14), dp(8))
            minimumHeight = dp(38)
            minHeight = dp(38)
            setOnClickListener { envManager.show() }
        }
        brandRow.addView(brandIcon)
        brandRow.addView(brandCol)
        brandRow.addView(envMgrBtn)
        loadingContainer.addView(brandRow)

        titleText = TextView(this).apply {
            text = getString(R.string.boot_preparing_title)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(0, dp(16), 0, dp(6))
        }
        loadingContainer.addView(titleText)

        detailText = TextView(this).apply {
            text = getString(R.string.boot_preparing_detail)
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(12))
        }
        loadingContainer.addView(detailText)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 5
            progressTintList = ColorStateList.valueOf(Color.parseColor("#FFA500"))
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#23262F"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(8)
            )
        }
        loadingContainer.addView(progressBar)

        logScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#111312"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(220)
            ).apply {
                topMargin = dp(18)
            }
        }
        logText = TextView(this).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            text = getString(R.string.boot_waiting_logs)
        }
        logScroll.addView(logText)
        loadingContainer.addView(logScroll)

        errorButtonBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(16)
            }
        }
        retryOrStartBtn = Button(this).apply {
            text = getString(R.string.btn_retry)
            isAllCaps = false
            setTextColor(Color.parseColor("#111827"))
            typeface = Typeface.DEFAULT_BOLD
            background = pillDrawable("#F59E0B")
            setPadding(dp(18), dp(8), dp(18), dp(8))
            minimumHeight = dp(40)
            minHeight = dp(40)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
            setOnClickListener {
                val primary = EnvironmentStore.getPrimaryEnv(this@MainActivity)
                startEnvFromUi(primary.id, makePrimary = true)
            }
        }
        resetBtn = Button(this).apply {
            text = getString(R.string.btn_reset_env)
            isAllCaps = false
            setTextColor(Color.parseColor("#FCA5A5"))
            typeface = Typeface.DEFAULT_BOLD
            background = pillDrawable("#2A1215", "#7F1D1D")
            setPadding(dp(16), dp(8), dp(16), dp(8))
            minimumHeight = dp(40)
            minHeight = dp(40)
            setOnClickListener { confirmResetPrimaryEnvironment() }
        }
        errorButtonBar.addView(retryOrStartBtn)
        errorButtonBar.addView(resetBtn)
        loadingContainer.addView(errorButtonBar)

        rootLayout.addView(loadingContainer)
        setContentView(rootLayout)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        downloads.attach(webView)
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                if (consoleMessage != null) {
                    Log.d(
                        "TaseoWebConsole",
                        "[${consoleMessage.messageLevel()}] ${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})"
                    )
                }
                return super.onConsoleMessage(consoleMessage)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                downloads.reset()
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                // Fixed WebView Origin Proxy:
                // Serve ALL requests for http://127.0.0.1:6767/* from the active UI-serving daemon
                // on 127.0.0.1:<6768..6799>, keeping WebView Origin permanently fixed so localStorage,
                // IndexedDB drafts, language, theme, and plugin approvals NEVER split across envs.
                val isFixedOrigin =
                    (uri.host == "127.0.0.1" || uri.host == "localhost") &&
                        uri.port == RuntimeConfig.UI_ORIGIN_PORT
                if (isFixedOrigin) {
                    return proxyFixedOriginRequest(request)
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val isLocalHost = uri.host == "127.0.0.1" || uri.host == "localhost"
                val isTaseoPort = uri.port == RuntimeConfig.UI_ORIGIN_PORT ||
                    uri.port in RuntimeConfig.DAEMON_PORT_MIN..RuntimeConfig.DAEMON_PORT_MAX
                if (isLocalHost && isTaseoPort) return false
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                }
                return true
            }
        }
    }

    /**
     * Transparently proxies a WebView request on fixed Origin `http://127.0.0.1:6767/...`
     * to the currently active UI-serving Paseo Daemon (`http://127.0.0.1:<daemonPort>/...`).
     * For HTML documents, injects the multi-host seed script for ALL running environments.
     */
    private fun proxyFixedOriginRequest(request: WebResourceRequest): WebResourceResponse? {
        val primaryId = EnvironmentStore.ensureLoaded(this).primaryEnvId
        val uiDaemon = DaemonService.getUiServingInstance(primaryId) ?: return null
        val uri = request.url
        val path = uri.encodedPath?.ifEmpty { "/" } ?: "/"
        val query = uri.encodedQuery?.let { "?$it" } ?: ""
        val upstreamUrl = "http://127.0.0.1:${uiDaemon.port}$path$query"

        return try {
            val conn = (URL(upstreamUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 10000
                instanceFollowRedirects = false
                requestMethod = request.method ?: "GET"
                // Request uncompressed bytes over loopback so WebResourceResponse streams cleanly
                setRequestProperty("Accept-Encoding", "identity")
                request.requestHeaders?.forEach { (k, v) ->
                    if (!k.equals("Host", ignoreCase = true) &&
                        !k.equals("Accept-Encoding", ignoreCase = true) &&
                        !k.equals("Connection", ignoreCase = true)
                    ) {
                        setRequestProperty(k, v)
                    }
                }
            }

            val code = conn.responseCode
            val reason = conn.responseMessage?.takeIf { it.isNotBlank() } ?: "OK"
            val rawContentType = conn.contentType ?: guessMimeType(path)
            val mimeType = rawContentType.substringBefore(';').trim().ifEmpty { guessMimeType(path) }
            val charset = Regex("charset=([^;\\s]+)", RegexOption.IGNORE_CASE)
                .find(rawContentType)?.groupValues?.get(1) ?: "utf-8"

            val respHeaders = mutableMapOf<String, String>()
            conn.headerFields?.forEach { (k, values) ->
                if (k == null || values.isNullOrEmpty()) return@forEach
                if (k.equals("Content-Encoding", ignoreCase = true) ||
                    k.equals("Transfer-Encoding", ignoreCase = true) ||
                    k.equals("Content-Length", ignoreCase = true) ||
                    k.equals("Connection", ignoreCase = true)
                ) return@forEach
                respHeaders[k] = values.joinToString(", ")
            }

            val stream = if (code in 200..399) conn.inputStream else (conn.errorStream ?: ByteArrayInputStream(ByteArray(0)))
            val rawBytes = stream.use { it.readBytes() }
            conn.disconnect()

            if (code == 200 && (request.isForMainFrame || mimeType.equals("text/html", ignoreCase = true))) {
                val html = rawBytes.toString(Charsets.UTF_8)
                val patched = injectMultiHostSeedHtml(html, primaryId)
                val patchedBytes = patched.toByteArray(Charsets.UTF_8)
                respHeaders["Cache-Control"] = "no-store"
                WebResourceResponse(
                    "text/html",
                    "utf-8",
                    200,
                    "OK",
                    respHeaders,
                    ByteArrayInputStream(patchedBytes)
                )
            } else {
                WebResourceResponse(
                    mimeType,
                    if (mimeType.startsWith("text/") || mimeType.contains("javascript") || mimeType.contains("json") || mimeType.contains("svg")) charset else null,
                    code,
                    reason,
                    respHeaders,
                    ByteArrayInputStream(rawBytes)
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Fixed-origin proxy failed for $path: ${e.message}")
            null
        }
    }

    /**
     * Seeds ALL currently running isolated Taseo environments into Paseo's `@paseo:daemon-registry`
     * while strictly preserving any external remote hosts the user added manually.
     * Primary environment is placed first and set as `__PASEO_INITIAL_DAEMON_CONNECTION__`.
     */
    private fun injectMultiHostSeedHtml(html: String, primaryEnvId: String): String {
        val snap = EnvironmentStore.ensureLoaded(this)
        val envById = snap.envs.associateBy { it.id }
        val running = DaemonService.getAllRunning()
            .filter { it.process.isAlive }
            .sortedByDescending { it.envId == primaryEnvId }

        val hostsArray = JSONArray()
        for (inst in running) {
            val latestName = envById[inst.envId]?.name ?: inst.envName
            val endpoint = "localhost:${inst.port}"
            val connId = "direct:$endpoint"
            hostsArray.put(JSONObject().apply {
                put("serverId", inst.serverId)
                put("label", latestName)
                put("password", inst.password)
                put("preferredConnectionId", connId)
                put("connections", JSONArray().apply {
                    put(JSONObject().apply {
                        put("id", connId)
                        put("type", "directTcp")
                        put("endpoint", endpoint)
                        put("useTls", false)
                    })
                })
            })
        }

        val primaryPort = running.firstOrNull()?.port ?: RuntimeConfig.DAEMON_PORT_MIN
        val safeHostsJson = JSONObject.quote(hostsArray.toString())
        val safePrimaryListen = JSONObject.quote("localhost:$primaryPort")

        val seedScript = """
            <script>
            (function() {
              try {
                // Point Paseo's web initial connection hint to the active primary daemon port
                window.__PASEO_INITIAL_DAEMON_CONNECTION__ = { listen: $safePrimaryListen, useTls: false };

                var regKey = "@paseo:daemon-registry";
                var managedKey = "@taseo:managed-server-ids";
                var approvalKey = "@paseo:plugin-execution-approvals";

                var activeHosts = JSON.parse($safeHostsJson);
                var activeById = {};
                var activeIds = [];
                for (var i = 0; i < activeHosts.length; i++) {
                  activeById[activeHosts[i].serverId] = activeHosts[i];
                  activeIds.push(activeHosts[i].serverId);
                }

                var prevManaged = [];
                try { prevManaged = JSON.parse(localStorage.getItem(managedKey) || "[]") || []; } catch (e0) {}
                var prevManagedSet = {};
                for (var m = 0; m < prevManaged.length; m++) prevManagedSet[prevManaged[m]] = true;

                var existing = [];
                try { existing = JSON.parse(localStorage.getItem(regKey) || "[]") || []; } catch (e1) {}
                if (!Array.isArray(existing)) existing = [];

                // Keep user-added external/remote hosts; remove stopped Taseo local hosts
                var preservedExternal = [];
                for (var j = 0; j < existing.length; j++) {
                  var item = existing[j];
                  if (!item || !item.serverId) continue;
                  if (activeById[item.serverId]) continue;
                  var isOldTaseo = !!prevManagedSet[item.serverId] || String(item.serverId).indexOf("srv_taseo_") === 0;
                  if (!isOldTaseo) {
                    preservedExternal.push(item);
                  }
                }

                var nextList = activeHosts.concat(preservedExternal);
                localStorage.setItem(regKey, JSON.stringify(nextList));
                localStorage.setItem(managedKey, JSON.stringify(activeIds));

                // Pre-approve only Taseo's own bundled control plugin on active Taseo local hosts
                var approvals = {};
                try { approvals = JSON.parse(localStorage.getItem(approvalKey) || "{}") || {}; } catch (e2) {}
                for (var k = 0; k < activeIds.length; k++) {
                  var sid = activeIds[k];
                  if (!approvals[sid] || typeof approvals[sid] !== "object") approvals[sid] = {};
                  if (!approvals[sid]["taseo-control"]) {
                    approvals[sid]["taseo-control"] = "approved";
                  }
                }
                localStorage.setItem(approvalKey, JSON.stringify(approvals));
              } catch (e) {
                console.error("[TaseoSeed]", e);
              }
            })();
            </script>
        """.trimIndent()

        // Strip any server-injected __PASEO_INITIAL_DAEMON_CONNECTION__ pointing to another port
        val cleanedHtml = html.replace(
            Regex("""window\.__PASEO_INITIAL_DAEMON_CONNECTION__\s*=\s*\{[^}]*\};?"""),
            ""
        )
        val headIdx = cleanedHtml.indexOf("<head>", ignoreCase = true)
        return if (headIdx >= 0) {
            cleanedHtml.substring(0, headIdx + 6) + "\n" + seedScript + "\n" + cleanedHtml.substring(headIdx + 6)
        } else {
            seedScript + "\n" + cleanedHtml
        }
    }

    private fun guessMimeType(path: String): String {
        val lower = path.lowercase()
        return when {
            lower.endsWith(".html") || lower == "/" -> "text/html"
            lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript"
            lower.endsWith(".css") -> "text/css"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".svg") -> "image/svg+xml"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".ico") -> "image/x-icon"
            lower.endsWith(".woff2") -> "font/woff2"
            lower.endsWith(".woff") -> "font/woff"
            lower.endsWith(".ttf") -> "font/ttf"
            else -> "application/octet-stream"
        }
    }

    /**
     * Multilingual (all 9 Paseo languages) & RTL-aware Android back-gesture handler.
     */
    private fun setupBackNavigation() {
        val jsDismissOrBack = """
            (function() {
              try {
                function isVisible(el) {
                  if (!el || !el.getBoundingClientRect) return false;
                  var r = el.getBoundingClientRect();
                  if (r.width <= 0 || r.height <= 0) return false;
                  var st = window.getComputedStyle(el);
                  return st && st.visibility !== 'hidden' && st.display !== 'none' && parseFloat(st.opacity || '1') > 0.05;
                }

                // 1. Dismiss open dialogs, modals, menus, popovers, or sheets
                var closeRe = /^(close|dismiss|cancel|关闭|取消|閉じる|キャンセル|닫기|취소|cerrar|cancelar|fermer|annuler|fechar|закрыть|отмена|إغلاق|إلغاء)$/i;
                var overlays = document.querySelectorAll('[role="dialog"], [aria-modal="true"], [role="menu"], [role="listbox"], [data-state="open"]');
                for (var i = overlays.length - 1; i >= 0; i--) {
                  var ov = overlays[i];
                  if (!isVisible(ov)) continue;
                  var btns = ov.querySelectorAll('button, [role="button"]');
                  for (var b = 0; b < btns.length; b++) {
                    var cb = btns[b];
                    if (!isVisible(cb)) continue;
                    var al = (cb.getAttribute('aria-label') || '').trim();
                    if (closeRe.test(al)) {
                      cb.click();
                      return 'handled:overlay_close';
                    }
                  }
                  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true, cancelable: true }));
                  return 'handled:overlay_escape';
                }

                // 2. Click explicit localized back / close-drawer buttons across all 9 Paseo languages
                var backRe = /^(go\s*back|back|navigate\s*back|close|close\s*drawer|close\s*sidebar|close\s*menu|dismiss|返回|关闭|关闭侧边栏|关闭菜单|戻る|閉じる|뒤로|닫기|volver|atrás|cerrar|retour|fermer|voltar|fechar|назад|закрыть|رجوع|عودة|إغلاق)$/i;
                var buttons = document.querySelectorAll('button, [role="button"], a[href]');
                for (var j = 0; j < buttons.length; j++) {
                  var btn = buttons[j];
                  if (!isVisible(btn)) continue;
                  var label = (btn.getAttribute('aria-label') || '').trim();
                  if (backRe.test(label)) {
                    btn.click();
                    return 'handled:button:' + label;
                  }
                }

                // 3. RTL-aware mobile sidebar drawer scrim dismissal (left edge in RTL Arabic, right edge in LTR)
                var vw = window.innerWidth || 0;
                var vh = window.innerHeight || 0;
                if (vw > 0 && vh > 0) {
                  var isRtl = (document.documentElement && document.documentElement.dir === 'rtl') ||
                    (window.getComputedStyle(document.documentElement).direction === 'rtl');
                  var probeX = Math.floor(vw * (isRtl ? 0.08 : 0.92));
                  var probe = document.elementFromPoint(probeX, Math.floor(vh * 0.5));
                  var cur = probe;
                  for (var d = 0; cur && d < 6; d++) {
                    var cs = window.getComputedStyle(cur);
                    var bg = cs ? cs.backgroundColor : '';
                    var rect = cur.getBoundingClientRect ? cur.getBoundingClientRect() : null;
                    if (rect && rect.width >= vw * 0.12 && rect.height >= vh * 0.55 && /rgba\(\s*0\s*,\s*0\s*,\s*0\s*,\s*0?\.[1-8]/.test(bg)) {
                      cur.click();
                      return 'handled:drawer_backdrop';
                    }
                    cur = cur.parentElement;
                  }
                }

                return 'try_history';
              } catch (e) {
                return 'try_history';
              }
            })();
        """.trimIndent()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.visibility != View.VISIBLE) {
                    handleDoubleBackToBackground()
                    return
                }
                webView.evaluateJavascript(jsDismissOrBack) { rawResult ->
                    val result = rawResult?.trim()?.trim('"') ?: "try_history"
                    if (result.startsWith("handled:")) {
                        return@evaluateJavascript
                    }
                    if (webView.canGoBack()) {
                        webView.goBack()
                    } else {
                        handleDoubleBackToBackground()
                    }
                }
            }
        })
    }

    private fun handleDoubleBackToBackground() {
        val now = System.currentTimeMillis()
        if (now - lastBackPressAtMs <= 2_000L) {
            lastBackPressAtMs = 0L
            moveTaskToBack(true)
        } else {
            lastBackPressAtMs = now
            Toast.makeText(this, getString(R.string.toast_press_back_again), Toast.LENGTH_SHORT).show()
        }
    }

    private fun observeRuntimeStates() {
        lifecycleScope.launch {
            combine(
                EnvironmentStore.snapshot,
                DaemonService.runningEnvs,
                BootstrapManager.states
            ) { snap, running, boots ->
                Triple(snap, running, boots)
            }.collect { (snap, running, boots) ->
                if (snap == null) return@collect
                val primary = snap.envs.firstOrNull { it.id == snap.primaryEnvId } ?: snap.envs.first()
                val primaryDistro = DistroCatalog.find(primary.distroId)
                envSubtitleText.text = "${primary.name} · ${primaryDistro.shortName}"

                val primaryInst = running[primary.id]?.takeIf { it.process.isAlive }
                val primaryBoot = boots[primary.id] ?: BootstrapState(envId = primary.id, envName = primary.name)

                if (primaryInst != null) {
                    // Primary environment is running -> show WebView on fixed Origin 127.0.0.1:6767
                    loadingContainer.visibility = View.GONE
                    webView.visibility = View.VISIBLE

                    val signature = buildRunningHostsSignature(primary.id, snap, running)
                    if (lastLoadedHostSignature != signature) {
                        lastLoadedHostSignature = signature
                        webView.loadUrl(RuntimeConfig.UI_ORIGIN_URL)
                    }
                    return@collect
                }

                // Primary environment is NOT running -> show Loading / Error / Stopped screen
                webView.visibility = View.GONE
                loadingContainer.visibility = View.VISIBLE

                if (primaryBoot.isRunning) {
                    titleText.text = primaryBoot.title.ifBlank { getString(R.string.boot_preparing_title) }
                    detailText.text = primaryBoot.detail.ifBlank { getString(R.string.boot_preparing_detail) }
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = primaryBoot.progressPercent
                    errorButtonBar.visibility = View.GONE
                } else if (primaryBoot.errorMessage != null) {
                    titleText.text = getString(R.string.boot_failed_title)
                    detailText.text = primaryBoot.errorMessage
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = primaryBoot.progressPercent
                    retryOrStartBtn.text = getString(R.string.btn_retry)
                    resetBtn.visibility = View.VISIBLE
                    errorButtonBar.visibility = View.VISIBLE
                } else if (!primary.desiredRunning) {
                    titleText.text = getString(R.string.boot_stopped_title)
                    detailText.text = getString(R.string.boot_stopped_detail, primary.name)
                    progressBar.visibility = View.GONE
                    retryOrStartBtn.text = getString(R.string.btn_start_env)
                    resetBtn.visibility = View.GONE
                    errorButtonBar.visibility = View.VISIBLE
                } else {
                    titleText.text = getString(R.string.boot_preparing_title)
                    detailText.text = getString(R.string.boot_preparing_detail)
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = 5
                    errorButtonBar.visibility = View.GONE
                }

                logText.text = primaryBoot.recentLogs.takeLast(30).joinToString("\n")
                    .ifEmpty { getString(R.string.boot_waiting_logs) }
                logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    private fun buildRunningHostsSignature(
        primaryId: String,
        snap: EnvRegistrySnapshot,
        running: Map<String, RunningEnvInstance>
    ): String {
        val envNames = snap.envs.associate { it.id to it.name }
        val entries = running.values
            .filter { it.process.isAlive }
            .sortedBy { it.envId }
            .joinToString("|") { "${it.envId}:${it.port}:${it.serverId}:${envNames[it.envId] ?: it.envName}" }
        return "$primaryId=>$entries"
    }

    private fun startPrimaryIfDesired() {
        val primary = EnvironmentStore.getPrimaryEnv(this)
        if (primary.desiredRunning) {
            startEnvFromUi(primary.id, makePrimary = true)
        }
    }

    private fun enterRunningEnv(envId: String) {
        EnvironmentStore.setPrimaryEnv(this, envId)
        DaemonService.touchActivity(envId)
        lastLoadedHostSignature = "" // force WebView re-seed with new primary first
        val snap = EnvironmentStore.ensureLoaded(this)
        val running = DaemonService.runningEnvs.value
        if (running[envId]?.process?.isAlive == true) {
            loadingContainer.visibility = View.GONE
            webView.visibility = View.VISIBLE
            lastLoadedHostSignature = buildRunningHostsSignature(envId, snap, running)
            webView.loadUrl(RuntimeConfig.UI_ORIGIN_URL)
        } else {
            startEnvFromUi(envId, makePrimary = true)
        }
    }

    private fun startEnvFromUi(envId: String, makePrimary: Boolean) {
        if (makePrimary) {
            EnvironmentStore.setPrimaryEnv(this, envId)
        }
        EnvironmentStore.updateEnv(this, envId) { it.copy(desiredRunning = true) }
        lifecycleScope.launch {
            val inst = BootstrapManager.ensureEnvReady(this@MainActivity, envId)
            val latest = BootstrapManager.getState(envId)
            if (inst == null && latest.capacityBlocked) {
                envManager.showCapacityBlockedDialog(envId, makePrimary)
            }
        }
    }

    private fun restartEnvFromUi(envId: String) {
        Toast.makeText(this, getString(R.string.toast_env_restarting), Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                DaemonService.stopEnvSync(this@MainActivity, envId, markUserStopped = false)
            }
            lastLoadedHostSignature = ""
            BootstrapManager.ensureEnvReady(this@MainActivity, envId)
        }
    }

    private fun stopEnvFromUi(envId: String) {
        val name = EnvironmentStore.getEnv(this, envId)?.name ?: envId
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                DaemonService.stopEnvSync(this@MainActivity, envId, markUserStopped = true)
            }
            Toast.makeText(this@MainActivity, getString(R.string.toast_env_stopped, name), Toast.LENGTH_SHORT).show()
        }
    }

    private fun resetAndStartEnv(envId: String) {
        lastLoadedHostSignature = ""
        lifecycleScope.launch {
            val ok = BootstrapManager.resetEnvironment(this@MainActivity, envId)
            if (ok) {
                BootstrapManager.ensureEnvReady(this@MainActivity, envId)
            }
        }
    }

    private fun confirmResetPrimaryEnvironment() {
        val primary = EnvironmentStore.getPrimaryEnv(this)
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(getString(R.string.dialog_reset_title))
            .setMessage(getString(R.string.dialog_reset_msg, primary.name))
            .setPositiveButton(getString(R.string.dialog_reset_confirm)) { _, _ ->
                resetAndStartEnv(primary.id)
            }
            .setNegativeButton(getString(R.string.btn_cancel), null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
