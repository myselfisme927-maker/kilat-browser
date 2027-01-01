package id.kilat.browser

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.KeyEvent
import android.view.View
import android.content.pm.ActivityInfo
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.net.URLEncoder

data class BrowserTab(
    val id: Int,
    var url: String = "about:blank",
    var title: String = "Tab Baru",
    var isIncognito: Boolean = false,
    var isDiscarded: Boolean = false,
    var lastActiveAt: Long = System.currentTimeMillis()
)

class MainActivity : AppCompatActivity() {
    private lateinit var omnibox: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var webContainer: FrameLayout
    private lateinit var tabCountBtn: Button
    private lateinit var btnLite: ImageButton

    private val tabs = mutableListOf<BrowserTab>()
    private val webViews = mutableMapOf<Int, WebView>()
    private var activeTabId = 0
    private var nextTabId = 1

    private var adBlockEnabled = true
    private var liteImagesOff = false
    private var liteJsOff = false
    private var blockedCount = 0

    // State untuk video Fullscreen (YouTube / HTML5 video)
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenContainer: FrameLayout? = null
    private var originalOrientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    // Simpan sesi login agar tetap masuk (seperti Chrome)
    private val memorySaverTimeoutMs = 180_000L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Aktifkan penyimpanan cookie penuh agar login kampus/Google/e-commerce berjalan normal
        CookieManager.getInstance().setAcceptCookie(true)

        omnibox = findViewById(R.id.omnibox)
        progressBar = findViewById(R.id.progressBar)
        webContainer = findViewById(R.id.webContainer)
        tabCountBtn = findViewById(R.id.btnTabs)
        btnLite = findViewById(R.id.btnLite)

        omnibox.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                navigateActive(omnibox.text.toString())
                true
            } else false
        }

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            currentWebView()?.let { if (it.canGoBack()) it.goBack() }
        }
        findViewById<ImageButton>(R.id.btnReload).setOnClickListener {
            currentWebView()?.reload()
        }
        tabCountBtn.setOnClickListener { showTabSwitcher() }
        btnLite.setOnClickListener { toggleLiteMenu() }
        findViewById<ImageButton>(R.id.btnMenu).setOnClickListener { showMainMenu() }

        val startUrl = intent?.dataString ?: "https://duckduckgo.com"
        openNewTab(startUrl, isIncognito = false)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }

    private fun currentTab(): BrowserTab? = tabs.firstOrNull { it.id == activeTabId }
    private fun currentWebView(): WebView? = webViews[activeTabId]

    private fun normalizeInput(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return "https://duckduckgo.com"
        if (text.startsWith("http://") || text.startsWith("https://")) return text
        if (!text.contains(" ") && text.contains(".")) return "https://$text"
        val q = URLEncoder.encode(text, "UTF-8")
        return "https://duckduckgo.com/?q=$q"
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebViewFor(tab: BrowserTab): WebView {
        val wv = WebView(this)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, !tab.isIncognito)

        wv.settings.apply {
            javaScriptEnabled = !liteJsOff
            javaScriptCanOpenWindowsAutomatically = false // Blokir pop-up iklan otomatis
            domStorageEnabled = true // Wajib agar login modern & SPA berjalan normal
            databaseEnabled = true
            loadsImagesAutomatically = !liteImagesOff
            blockNetworkImage = liteImagesOff
            cacheMode = if (tab.isIncognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(false)
            // Hapus penanda "; wv" agar situs seperti Google Sign-In / portal kampus mengizinkan login
            userAgentString = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                progressBar.progress = newProgress
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                tab.title = title?.takeIf { it.isNotBlank() } ?: tab.url
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                originalOrientation = requestedOrientation
                customView = view
                customViewCallback = callback

                val decor = window.decorView as FrameLayout
                fullscreenContainer = FrameLayout(this@MainActivity).apply {
                    setBackgroundColor(android.graphics.Color.BLACK)
                    addView(
                        view,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                }
                decor.addView(
                    fullscreenContainer,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
            }

            override fun onHideCustomView() {
                exitVideoFullscreen()
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme == "http" || scheme == "https") return false
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                } catch (_: Exception) {
                    true
                }
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                if (adBlockEnabled && AdBlockInterceptor.isBlocked(request?.url)) {
                    blockedCount++
                    return AdBlockInterceptor.emptyResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url != null) {
                    tab.url = url
                    if (tab.id == activeTabId) omnibox.setText(url)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                CookieManager.getInstance().flush()
                if (adBlockEnabled) {
                    AdBlockInterceptor.injectCosmeticFilter(view)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    val html = """
                        <html><body style="font-family:sans-serif;background:#0b1120;color:#f8fafc;padding:24px;text-align:center;">
                        <h2>Tidak dapat memuat halaman</h2>
                        <p style="color:#94a3b8;">Periksa koneksi internet atau alamat situs kamu.</p>
                        <button onclick="location.reload()" style="padding:10px 18px;border:none;border-radius:8px;background:#2dd4bf;color:#042f2e;font-weight:bold;">Coba Lagi</button>
                        </body></html>
                    """.trimIndent()
                    view?.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                }
            }
        }

        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val req = DownloadManager.Request(Uri.parse(url))
            req.setMimeType(mimeType)
            req.addRequestHeader("User-Agent", userAgent)
            req.addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            req.setTitle(fileName)
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
            Toast.makeText(this, "Mengunduh $fileName...", Toast.LENGTH_SHORT).show()
        }

        return wv
    }

    private fun openNewTab(url: String, isIncognito: Boolean) {
        discardIdleTabs()
        val tab = BrowserTab(id = nextTabId++, url = url, isIncognito = isIncognito)
        tabs.add(tab)
        switchToTab(tab.id)
    }

    private fun switchToTab(id: Int) {
        val tab = tabs.firstOrNull { it.id == id } ?: return
        activeTabId = tab.id
        tab.lastActiveAt = System.currentTimeMillis()
        val wv = webViews[tab.id] ?: createWebViewFor(tab).also {
            webViews[tab.id] = it
            it.loadUrl(tab.url)
        }
        tab.isDiscarded = false
        webContainer.removeAllViews()
        webContainer.addView(wv)
        omnibox.setText(tab.url)
        tabCountBtn.text = tabs.size.toString()
        discardIdleTabs()
    }

    private fun discardIdleTabs() {
        val now = System.currentTimeMillis()
        for (t in tabs) {
            if (t.id == activeTabId) continue
            if (!t.isDiscarded && (now - t.lastActiveAt) > memorySaverTimeoutMs) {
                webViews.remove(t.id)?.destroy()
                t.isDiscarded = true
            }
        }
    }

    private fun navigateActive(raw: String) {
        val url = normalizeInput(raw)
        val tab = currentTab() ?: return
        tab.url = url
        currentWebView()?.loadUrl(url)
    }

    private fun promptFindInPage() {
        val input = EditText(this).apply { hint = "Cari kata di halaman..." }
        AlertDialog.Builder(this)
            .setTitle("Cari di Halaman")
            .setView(input)
            .setPositiveButton("Cari") { _, _ ->
                currentWebView()?.findAllAsync(input.text.toString())
            }
            .setNeutralButton("Berikutnya") { _, _ ->
                currentWebView()?.findNext(true)
            }
            .setNegativeButton("Tutup") { _, _ ->
                currentWebView()?.clearMatches()
            }
            .show()
    }

    private fun showTabSwitcher() {
        val labels = tabs.map {
            val tag = buildString {
                if (it.isIncognito) append("[Privat] ")
                if (it.isDiscarded) append("[Tidur] ")
            }
            "$tag${it.title.take(32)}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Tab (${tabs.size}) • Iklan Diblokir: $blockedCount")
            .setItems(labels) { _, idx -> switchToTab(tabs[idx].id) }
            .setPositiveButton("Tab Baru") { _, _ -> openNewTab("https://duckduckgo.com", false) }
            .setNeutralButton("Incognito") { _, _ -> openNewTab("https://duckduckgo.com", true) }
            .setNegativeButton("Tutup") { d, _ -> d.dismiss() }
            .show()
    }

    private fun toggleLiteMenu() {
        val items = arrayOf(
            "Ad-Blocker: ${if (adBlockEnabled) "AKTIF" else "Mati"}",
            "Matikan Gambar (Hemat Kuota): ${if (liteImagesOff) "AKTIF" else "Mati"}",
            "Matikan JavaScript (Ultra Ringan): ${if (liteJsOff) "AKTIF" else "Mati"}"
        )
        AlertDialog.Builder(this)
            .setTitle("Mode Hemat Spek Kentang")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> adBlockEnabled = !adBlockEnabled
                    1 -> liteImagesOff = !liteImagesOff
                    2 -> liteJsOff = !liteJsOff
                }
                currentWebView()?.settings?.apply {
                    loadsImagesAutomatically = !liteImagesOff
                    blockNetworkImage = liteImagesOff
                    javaScriptEnabled = !liteJsOff
                }
                currentWebView()?.reload()
            }
            .show()
    }

    private fun showMainMenu() {
        val items = arrayOf(
            "Tab Baru",
            "Tab Incognito",
            "Cari di Halaman",
            "Tidurkan Tab Background Sekarang",
            "Hapus Cache & Cookie",
            "Bagikan Tautan"
        )
        AlertDialog.Builder(this)
            .setTitle("Kilat Browser")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openNewTab("https://duckduckgo.com", false)
                    1 -> openNewTab("https://duckduckgo.com", true)
                    2 -> promptFindInPage()
                    3 -> {
                        val before = webViews.size
                        for (t in tabs) {
                            if (t.id != activeTabId) {
                                webViews.remove(t.id)?.destroy()
                                t.isDiscarded = true
                            }
                        }
                        Toast.makeText(this, "RAM dibebaskan dari ${before - webViews.size} tab", Toast.LENGTH_SHORT).show()
                    }
                    4 -> {
                        currentWebView()?.clearCache(true)
                        CookieManager.getInstance().removeAllCookies(null)
                        Toast.makeText(this, "Cache & cookie dibersihkan", Toast.LENGTH_SHORT).show()
                    }
                    5 -> {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, currentTab()?.url ?: "")
                        }
                        startActivity(Intent.createChooser(share, "Bagikan"))
                    }
                }
            }
            .show()
    }

    private fun exitVideoFullscreen() {
        val container = fullscreenContainer ?: return
        val decor = window.decorView as FrameLayout
        decor.removeView(container)
        fullscreenContainer = null
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        requestedOrientation = originalOrientation
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customView != null) {
            exitVideoFullscreen()
            return
        }
        val wv = currentWebView()
        if (wv != null && wv.canGoBack()) wv.goBack() else super.onBackPressed()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE) {
            for (t in tabs) {
                if (t.id != activeTabId) {
                    webViews.remove(t.id)?.destroy()
                    t.isDiscarded = true
                }
            }
        }
    }
}
