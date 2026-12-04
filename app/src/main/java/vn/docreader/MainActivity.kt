package vn.docreader

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.pm.PackageManager
import android.os.Environment
import android.provider.MediaStore
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class MainActivity : ComponentActivity() {

    companion object {
        /** Nơi đăng giao diện mới nhất (GitHub Pages của kho chứa). */
        const val UPDATE_BASE = "https://lexuanbach-git.github.io/doc-reader/"
        /** Nơi đăng APK mới (GitHub Releases của kho chứa). */
        const val RELEASES_API = "https://api.github.com/repos/LeXuanBach-git/doc-reader/releases/latest"
        private val SAFE_NAME = Regex("^[A-Za-z0-9._-]+$")
    }

    private lateinit var web: WebView
    private var pageReady = false

    /** Thư mục chứa giao diện đã tải về; ưu tiên hơn bản đóng gói trong APK. */
    private val webDir by lazy { File(filesDir, "web").apply { mkdirs() } }

    /** File nhận từ app khác (Zalo...), phục vụ cho trang qua đường dẫn /incoming/ */
    private var incomingUri: Uri? = null
    private var incomingMime: String = "application/octet-stream"
    private var pendingName: String? = null

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    /** Chọn file qua hộp thoại hệ thống, xin giữ quyền đọc + ghi để "Lưu" ghi thẳng vào file gốc */
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (e: Exception) {
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            }
            web.evaluateJavascript("window.appPicked && window.appPicked(${JSONObject.quote(uri.toString())})", null)
        }
        fileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
        fileCallback = null
    }

    /** Lưu file do trang gửi (ví dụ Excel đã sửa) vào nơi người dùng chọn */
    private var pendingSave: ByteArray? = null
    private val saveDoc = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val bytes = pendingSave
        pendingSave = null
        val uri = r.data?.data
        val result = when {
            r.resultCode != Activity.RESULT_OK || uri == null -> "cancel"
            bytes == null -> "error"
            else -> try {
                contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                "ok"
            } catch (e: Exception) {
                "error"
            }
        }
        web.evaluateJavascript("window.appSaved && window.appSaved('$result')", null)
    }

    /** Cầu nối cho trang: window.AndroidBridge.saveFile / shareFile */
    inner class Bridge {
        @JavascriptInterface
        fun saveFile(name: String, mime: String, base64: String) {
            val bytes = try { Base64.decode(base64, Base64.DEFAULT) } catch (e: Exception) { return }
            runOnUiThread { saveAs(name, mime, bytes) }
        }

        /** Ghi thẳng vào file gốc; nếu file gốc chỉ cho đọc (ví dụ mở từ Zalo) thì hỏi nơi lưu bản mới */
        @JavascriptInterface
        fun writeFile(uri: String, name: String, mime: String, base64: String) {
            val bytes = try { Base64.decode(base64, Base64.DEFAULT) } catch (e: Exception) { return }
            Thread {
                var ok = false
                val u = Uri.parse(uri)
                if (u.scheme == "content") {
                    for (m in arrayOf("wt", "rwt")) {
                        try {
                            val os = contentResolver.openOutputStream(u, m)
                            if (os != null) { os.use { it.write(bytes) }; ok = true; break }
                        } catch (e: Exception) {}
                    }
                }
                if (ok) { js("window.appSaved && window.appSaved('ok-src')"); return@Thread }
                // file gốc chỉ cho đọc: lưu bản sao vào Tải xuống/Đọc tài liệu
                val saved = saveToDownloads(name, mime, bytes)
                if (saved != null) js("window.appSaved && window.appSaved('copy-ro', ${JSONObject.quote(saved)})")
                else runOnUiThread {
                    web.evaluateJavascript("window.appSaved && window.appSaved('fallback')", null)
                    saveAs(name, mime, bytes)
                }
            }.start()
        }

        /** Lưu bản sao vào File của tôi › Tải xuống › Đọc tài liệu (Android 10 trở lên không cần hỏi) */
        @JavascriptInterface
        fun saveCopy(name: String, mime: String, base64: String) {
            val bytes = try { Base64.decode(base64, Base64.DEFAULT) } catch (e: Exception) { return }
            Thread {
                val saved = saveToDownloads(name, mime, bytes)
                if (saved != null) js("window.appSaved && window.appSaved('copy', ${JSONObject.quote(saved)})")
                else runOnUiThread { saveAs(name, mime, bytes) }
            }.start()
        }

        /** File đang mở có cho phép ghi đè không */
        @JavascriptInterface
        fun canWrite(uri: String): Boolean {
            return try {
                val u = Uri.parse(uri)
                if (u.scheme != "content") return false
                contentResolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission } ||
                    checkCallingOrSelfUriPermission(u, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
            } catch (e: Exception) { false }
        }

        @JavascriptInterface
        fun shareFile(name: String, mime: String, base64: String) {
            try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                val dir = File(cacheDir, "share").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val f = File(dir, safeName(name))
                f.writeBytes(bytes)
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                val send = Intent(Intent.ACTION_SEND)
                    .setType(mime)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri(f.name, uri)
                runOnUiThread { startActivity(Intent.createChooser(send, "Chia sẻ")) }
            } catch (e: Exception) {
                runOnUiThread { web.evaluateJavascript("window.appSaved && window.appSaved('error')", null) }
            }
        }

        @JavascriptInterface
        fun version(): Int = 5

        @JavascriptInterface
        fun appVersion(): Long = currentVersion()

        @JavascriptInterface
        fun checkUpdate() = checkApkUpdate(true)

        @JavascriptInterface
        fun installUpdate() = runOnUiThread { startInstall() }
    }

    // ---------- Cập nhật APK ngay trong app (từ GitHub Releases) ----------

    private var apkUrl: String? = null
    private var wantInstall = false
    private var apkChecked = false
    @Volatile private var downloading = false

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }

    private fun currentVersion(): Long {
        val info = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }

    /** Hỏi GitHub bản APK mới nhất; nếu số phiên bản lớn hơn bản đang cài thì báo cho trang. */
    private fun checkApkUpdate(manual: Boolean) {
        Thread {
            try {
                val c = URL(RELEASES_API).openConnection() as HttpURLConnection
                c.connectTimeout = 8000
                c.readTimeout = 15000
                c.setRequestProperty("Accept", "application/vnd.github+json")
                if (c.responseCode != 200) {
                    if (manual) js("window.appApkState && window.appApkState('none')")
                    return@Thread
                }
                val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val latest = j.optString("tag_name").removePrefix("v").toLongOrNull()
                val assets = j.optJSONArray("assets")
                var url: String? = null
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) { url = a.optString("browser_download_url"); break }
                }
                if (latest != null && url != null && latest > currentVersion()) {
                    apkUrl = url
                    js("window.appApkUpdate && window.appApkUpdate($latest)")
                } else if (manual) {
                    js("window.appApkState && window.appApkState('latest')")
                }
            } catch (e: Exception) {
                if (manual) js("window.appApkState && window.appApkState('error')")
            }
        }.start()
    }

    /** Tải APK rồi mở trình cài đặt của Android; người dùng chỉ cần bấm "Cập nhật". */
    private fun startInstall() {
        val url = apkUrl ?: run { checkApkUpdate(true); return }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            wantInstall = true
            js("window.appApkState && window.appApkState('permission')")
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                js("window.appApkState && window.appApkState('error')")
            }
            return
        }
        if (downloading) return
        downloading = true
        Thread {
            try {
                val dir = File(cacheDir, "apk").apply { mkdirs() }
                val f = File(dir, "update.apk")
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 30000
                c.instanceFollowRedirects = true
                if (c.responseCode != 200) throw Exception("HTTP ${c.responseCode}")
                val total = c.contentLengthLong
                var done = 0L
                var last = -1
                c.inputStream.use { input ->
                    f.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != last) { last = pct; js("window.appApkProgress && window.appApkProgress($pct)") }
                            }
                        }
                    }
                }
                val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
                val i = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                js("window.appApkState && window.appApkState('ready')")
                runOnUiThread { startActivity(i) }
            } catch (e: Exception) {
                js("window.appApkState && window.appApkState('error')")
            } finally {
                downloading = false
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        // Quay lại từ màn hình cấp quyền "cài ứng dụng không xác định" thì cài tiếp
        if (wantInstall && (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls())) {
            wantInstall = false
            startInstall()
        }
    }

    private fun saveToDownloads(name: String, mime: String, bytes: ByteArray): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        return try {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName(name))
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Đọc tài liệu")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return null
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
            v.clear()
            v.put(MediaStore.MediaColumns.IS_PENDING, 0)
            contentResolver.update(uri, v, null, null)
            displayName(uri)
        } catch (e: Exception) {
            null
        }
    }

    private fun saveAs(name: String, mime: String, bytes: ByteArray) {
        pendingSave = bytes
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mime)
            .putExtra(Intent.EXTRA_TITLE, safeName(name))
        try { saveDoc.launch(i) } catch (e: Exception) {
            pendingSave = null
            web.evaluateJavascript("window.appSaved && window.appSaved('error')", null)
        }
    }

    private fun safeName(n: String): String =
        n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").take(120).ifBlank { "tai-lieu" }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/") { path -> serveUi(path) }
            .addPathHandler("/incoming/") { _ ->
                val uri = incomingUri ?: return@addPathHandler null
                try {
                    WebResourceResponse(incomingMime, null, contentResolver.openInputStream(uri))
                } catch (e: Exception) {
                    null
                }
            }
            .build()

        web = WebView(this)
        setContentView(web)

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == "appassets.androidplatform.net") return false
                // Liên kết trong tài liệu: mở bằng trình duyệt của máy
                try { startActivity(Intent(Intent.ACTION_VIEW, url)) } catch (_: Exception) {}
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                pageReady = true
                deliverPending()
                if (!apkChecked) { apkChecked = true; checkApkUpdate(false) }
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    pickFile.launch(arrayOf("*/*")); true
                } catch (e: Exception) {
                    fileCallback = null; false
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("window.appBack ? window.appBack() : false") { handled ->
                    if (handled != "true") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        web.addJavascriptInterface(Bridge(), "AndroidBridge")
        handleIntent(intent)
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
        checkForUpdate()
    }

    // ---------- Giao diện: bản đã tải về (nếu có) hoặc bản trong APK ----------

    private fun serveUi(path: String): WebResourceResponse? {
        return try {
            val cached = File(webDir, path)
            val stream: InputStream =
                if (SAFE_NAME.matches(path) && cached.isFile) FileInputStream(cached) else assets.open(path)
            WebResourceResponse(mimeOf(path), if (mimeOf(path).startsWith("text/") || path.endsWith(".js")) "utf-8" else null, stream)
        } catch (e: Exception) {
            null
        }
    }

    private fun mimeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html" -> "text/html"
        "js" -> "application/javascript"
        "css" -> "text/css"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        else -> "application/octet-stream"
    }

    private fun sha256(stream: InputStream): String = stream.use {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = it.read(buf); if (n < 0) break
            md.update(buf, 0, n)
        }
        md.digest().joinToString("") { b -> "%02x".format(b) }
    }

    private fun activeHash(name: String): String? = try {
        val f = File(webDir, name)
        sha256(if (f.isFile) FileInputStream(f) else assets.open(name))
    } catch (e: Exception) {
        null
    }

    private fun download(url: String): ByteArray? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 20000
        c.useCaches = false
        if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null
    } catch (e: Exception) {
        null
    }

    /**
     * Đọc version.json trên GitHub Pages: {"files":{"index.html":"<sha256>"}}.
     * File nào khác bản đang dùng thì tải về, kiểm tra sha256 rồi mới thay.
     */
    private fun checkForUpdate() {
        Thread {
            val stamp = System.currentTimeMillis()
            val json = download("${UPDATE_BASE}version.json?t=$stamp") ?: return@Thread
            val files = try {
                JSONObject(String(json, Charsets.UTF_8)).getJSONObject("files")
            } catch (e: Exception) {
                return@Thread
            }
            var changed = false
            for (name in files.keys()) {
                if (!SAFE_NAME.matches(name)) continue
                val want = files.optString(name).lowercase()
                if (want.length != 64 || activeHash(name) == want) continue
                val bytes = download("$UPDATE_BASE$name?v=$want") ?: continue
                if (sha256(bytes.inputStream()) != want) continue
                val tmp = File(webDir, "$name.tmp")
                tmp.writeBytes(bytes)
                if (tmp.renameTo(File(webDir, name))) changed = true else tmp.delete()
            }
            if (changed) runOnUiThread {
                web.evaluateJavascript("window.appUpdated && window.appUpdated()", null)
            }
        }.start()
    }

    // ---------- Nhận file từ Zalo / app khác ----------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        uri ?: return
        incomingUri = uri
        incomingMime = intent.type ?: contentResolver.getType(uri) ?: "application/octet-stream"
        pendingName = displayName(uri)
        deliverPending()
    }

    private fun deliverPending() {
        val name = pendingName ?: return
        if (!pageReady) return
        pendingName = null
        val arg = JSONObject.quote(name)
        val src = JSONObject.quote(incomingUri?.toString() ?: "")
        web.evaluateJavascript("window.openFromApp && window.openFromApp($arg, $src || null)", null)
    }

    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getString(0)
                    if (!n.isNullOrBlank()) return n
                }
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/') ?: "tai-lieu"
    }
}
