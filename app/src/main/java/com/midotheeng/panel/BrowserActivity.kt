package com.midotheeng.panel

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import java.net.URLEncoder

private val BInk = Color(0xFF16181D)
private val BPaper = Color(0xFFF4F1EA)
private val BBar = Color(0xFFFFFFFF)
private val BEmber = Color(0xFFE8553A)
private val BMuted = Color(0xFF6E6A63)
private val BLine = Color(0xFFE2DDD2)

/** One open tab: its WebView plus the bits the UI shows. */
class Tab(val web: WebView) {
    var url by mutableStateOf(web.url ?: "")
    var title by mutableStateOf("")
    var progress by mutableIntStateOf(100)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var desktop by mutableStateOf(false)
}

/**
 * Panel's own browser: tabs, address/search bar, back/forward, downloads, file uploads,
 * pop-up windows as tabs, desktop mode, full-screen video. Sign-ins stay between visits.
 *
 * Battery: every tab is paused (timers, JS, media) the moment the browser leaves the screen,
 * and tabs in the background are paused even while it's open.
 */
class BrowserActivity : ComponentActivity() {

    private val tabs = mutableStateListOf<Tab>()
    private var current by mutableIntStateOf(0)
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var fullView by mutableStateOf<View?>(null)
    private var fullCallback: WebChromeClient.CustomViewCallback? = null

    private val pickFiles = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        fileCallback?.onReceiveValue(uris.toTypedArray())
        fileCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Store.load(this)
        CookieManager.getInstance().setAcceptCookie(true)

        val saved = prefs().getString("tabs", null)?.let { raw ->
            runCatching { JSONArray(raw).let { a -> List(a.length()) { a.getString(it) } } }.getOrNull()
        }.orEmpty().filter { it.startsWith("http") }
        saved.forEach { addTab(it, select = false) }
        current = prefs().getInt("current", 0).coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
        handle(intent)
        if (tabs.isEmpty()) addTab(HOME)

        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = BInk, background = BPaper, surface = BBar)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Screen() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Opens the link it was started with — reusing a tab already on the same site. */
    private fun handle(i: Intent?) {
        val url = i?.dataString ?: i?.getStringExtra("url") ?: return
        val host = Uri.parse(url).host?.removePrefix("www.")
        val same = tabs.indexOfFirst { host != null && Uri.parse(it.url).host?.removePrefix("www.") == host }
        if (same >= 0) select(same) else addTab(url)
    }

    private fun prefs() = getSharedPreferences("browser", Context.MODE_PRIVATE)

    // ---------- Tabs ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWeb(): Pair<WebView, Tab> {
        val web = WebView(this)
        val tab = Tab(web)
        web.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = mobileUa(userAgentString)
        }
        // Survey sites hop between domains; third-party cookies keep you signed in through the hops.
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val u = req.url
                return when (u.scheme) {
                    "http", "https", "about", "data", "blob", "javascript" -> false
                    else -> { // mailto:, tel:, intent:, market: … → the right app
                        runCatching {
                            val i = if (u.scheme == "intent") Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME)
                            else Intent(Intent.ACTION_VIEW, u)
                            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        true
                    }
                }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                tab.url = url ?: tab.url; tab.progress = 5; refresh(tab)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                tab.url = url ?: tab.url; tab.progress = 100; refresh(tab)
                CookieManager.getInstance().flush()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                tab.url = url ?: tab.url; refresh(tab)
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) { tab.progress = p }
            override fun onReceivedTitle(view: WebView, t: String?) { tab.title = t.orEmpty() }

            override fun onShowFileChooser(
                view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams,
            ): Boolean {
                fileCallback?.onReceiveValue(arrayOf())
                fileCallback = cb
                val type = params.acceptTypes.firstOrNull { it.isNotBlank() } ?: "*/*"
                return runCatching { pickFiles.launch(type); true }.getOrElse { fileCallback = null; false }
            }

            // Pop-ups and target=_blank links open as a new tab.
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, msg: Message): Boolean {
                val (w, t) = newWeb()
                tabs.add(current + 1, t)
                select(current + 1)
                (msg.obj as WebView.WebViewTransport).webView = w
                msg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                val i = tabs.indexOfFirst { it.web == window }
                if (i >= 0) closeTab(i)
            }

            override fun onShowCustomView(v: View, cb: CustomViewCallback) {
                fullCallback?.onCustomViewHidden()
                fullView = v; fullCallback = cb
            }

            override fun onHideCustomView() {
                fullView = null; fullCallback = null
            }
        }

        web.setDownloadListener { url, ua, disposition, mime, _ ->
            runCatching {
                val name = URLUtil.guessFileName(url, disposition, mime)
                val req = DownloadManager.Request(Uri.parse(url))
                    .setMimeType(mime)
                    .addRequestHeader("User-Agent", ua)
                    .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                    .setTitle(name)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                getSystemService(DownloadManager::class.java).enqueue(req)
                Toast.makeText(this, "بينزل: $name", Toast.LENGTH_SHORT).show()
            }.onFailure {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }
        }
        return web to tab
    }

    private fun refresh(t: Tab) {
        t.canBack = t.web.canGoBack(); t.canForward = t.web.canGoForward()
    }

    private fun addTab(url: String, select: Boolean = true) {
        val (_, t) = newWeb()
        tabs.add(t)
        t.url = url
        t.web.loadUrl(url)
        if (select) select(tabs.lastIndex) else t.web.onPause()
    }

    private fun select(i: Int) {
        if (i !in tabs.indices) return
        tabs.forEachIndexed { j, t -> if (j == i) t.web.onResume() else t.web.onPause() }
        current = i
    }

    private fun closeTab(i: Int) {
        if (i !in tabs.indices) return
        val t = tabs.removeAt(i)
        (t.web.parent as? ViewGroup)?.removeView(t.web)
        t.web.destroy()
        if (tabs.isEmpty()) { finish(); return }
        val next = if (i < current) current - 1 else current
        select(next.coerceIn(0, tabs.lastIndex))
    }

    private fun setDesktop(t: Tab, on: Boolean) {
        t.desktop = on
        val s = t.web.settings
        s.userAgentString = if (on) DESKTOP_UA else mobileUa(WebSettings.getDefaultUserAgent(this))
        t.web.reload()
    }

    // ---------- Lifecycle (battery) ----------

    override fun onPause() {
        super.onPause()
        tabs.forEach { it.web.onPause() }
        tabs.firstOrNull()?.web?.pauseTimers() // timers are global to all WebViews
        CookieManager.getInstance().flush()
        prefs().edit()
            .putString("tabs", JSONArray(tabs.map { it.url }.filter { it.startsWith("http") }).toString())
            .putInt("current", current).apply()
    }

    override fun onResume() {
        super.onResume()
        tabs.firstOrNull()?.web?.resumeTimers()
        tabs.getOrNull(current)?.web?.onResume()
    }

    override fun onDestroy() {
        tabs.forEach { (it.web.parent as? ViewGroup)?.removeView(it.web); it.web.destroy() }
        super.onDestroy()
    }

    // ---------- UI ----------

    @Composable
    private fun Screen() {
        val tab = tabs.getOrNull(current) ?: return
        var showTabs by remember { mutableStateOf(false) }
        var menu by remember { mutableStateOf(false) }
        val focus = LocalFocusManager.current

        BackHandler {
            when {
                fullView != null -> { fullCallback?.onCustomViewHidden(); fullView = null; fullCallback = null }
                showTabs -> showTabs = false
                tab.web.canGoBack() -> tab.web.goBack()
                tabs.size > 1 -> closeTab(current)
                else -> finish()
            }
        }

        fullView?.let { v ->
            AndroidView(factory = { ctx ->
                FrameLayout(ctx).apply { setBackgroundColor(android.graphics.Color.BLACK) }
            }, update = { fl ->
                if (v.parent != fl) { (v.parent as? ViewGroup)?.removeView(v); fl.removeAllViews(); fl.addView(v) }
            }, modifier = Modifier.fillMaxSize())
            return
        }

        Column(Modifier.fillMaxSize().background(BBar).windowInsetsPadding(WindowInsets.systemBars).imePadding()) {
            // Address bar
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                AddressBar(tab) { input ->
                    focus.clearFocus()
                    tab.web.loadUrl(toUrl(input))
                }
                IconButton(onClick = { if (tab.progress < 100) tab.web.stopLoading() else tab.web.reload() }) {
                    Icon(if (tab.progress < 100) Icons.Filled.Close else Icons.Filled.Refresh, "تحديث", tint = BInk)
                }
            }
            if (tab.progress in 1..99) LinearProgressIndicator(
                progress = { tab.progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp),
                color = BEmber, trackColor = Color.Transparent,
            ) else Spacer(Modifier.height(2.dp).fillMaxWidth().background(BLine))

            // Page
            Box(Modifier.weight(1f).fillMaxWidth().background(Color.White)) {
                key(tab) {
                    AndroidView(
                        factory = { ctx ->
                            FrameLayout(ctx).apply {
                                (tab.web.parent as? ViewGroup)?.removeView(tab.web)
                                addView(tab.web)
                            }
                        },
                        update = { fl ->
                            if (tab.web.parent != fl) { (tab.web.parent as? ViewGroup)?.removeView(tab.web); fl.removeAllViews(); fl.addView(tab.web) }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // Bottom bar
            HorizontalDivider(color = BLine)
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { tab.web.goBack() }, enabled = tab.canBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", tint = if (tab.canBack) BInk else BLine)
                }
                IconButton(onClick = { tab.web.goForward() }, enabled = tab.canForward) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, "قدام", tint = if (tab.canForward) BInk else BLine)
                }
                IconButton(onClick = { finish() }) { Icon(Icons.Filled.Home, "Panel", tint = BInk) }
                // Tab counter
                Box(
                    Modifier.size(48.dp).clickable { showTabs = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(24.dp).border(2.dp, BInk, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) { Text("${tabs.size}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BInk) }
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "المزيد", tint = BInk) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("تاب جديدة") }, onClick = { menu = false; addTab(HOME) })
                        DropdownMenuItem(
                            text = { Text("نسخة الكمبيوتر") },
                            trailingIcon = { Checkbox(checked = tab.desktop, onCheckedChange = null) },
                            onClick = { menu = false; setDesktop(tab, !tab.desktop) },
                        )
                        DropdownMenuItem(text = { Text("انسخ اللينك") }, onClick = {
                            menu = false
                            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", tab.url))
                            Toast.makeText(this@BrowserActivity, "اتنسخ", Toast.LENGTH_SHORT).show()
                        })
                        DropdownMenuItem(text = { Text("شارك") }, onClick = {
                            menu = false
                            startActivity(Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, tab.url), null,
                            ))
                        })
                        DropdownMenuItem(text = { Text("افتح في متصفح تاني") }, onClick = {
                            menu = false
                            runCatching {
                                startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(tab.url)), null))
                            }
                        })
                        DropdownMenuItem(text = { Text("التنزيلات") }, onClick = {
                            menu = false
                            runCatching { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
                        })
                        DropdownMenuItem(text = { Text("قفل التاب") }, onClick = { menu = false; closeTab(current) })
                    }
                }
            }
        }

        if (showTabs) TabsSheet(onClose = { showTabs = false })
    }

    @Composable
    private fun AddressBar(tab: Tab, onGo: (String) -> Unit) {
        var focused by remember { mutableStateOf(false) }
        var edit by remember(tab) { mutableStateOf(TextFieldValue(tab.url)) }
        LaunchedEffect(tab.url, focused) { if (!focused) edit = TextFieldValue(tab.url) }
        val secure = tab.url.startsWith("https://")
        Row(
            Modifier.fillMaxWidth(0.86f).clip(RoundedCornerShape(50)).background(BPaper).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!focused && secure) {
                Icon(Icons.Filled.Lock, null, tint = BMuted, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
            }
            BasicTextField(
                value = if (focused) edit else TextFieldValue(shortUrl(tab.url)),
                onValueChange = { edit = it },
                singleLine = true,
                textStyle = TextStyle(fontSize = 15.sp, color = BInk),
                cursorBrush = SolidColor(BEmber),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onGo(edit.text) }),
                modifier = Modifier.fillMaxWidth().onFocusChanged {
                    if (it.isFocused && !focused) edit = TextFieldValue(tab.url, TextRange(0, tab.url.length))
                    focused = it.isFocused
                },
            )
        }
    }

    @Composable
    private fun TabsSheet(onClose: () -> Unit) {
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text("التابات (${tabs.size})") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(tabs, key = { _, t -> t.hashCode() }) { i, t ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (i == current) BPaper else Color.Transparent)
                                .border(1.dp, if (i == current) BInk else BLine, RoundedCornerShape(12.dp))
                                .clickable { select(i); onClose() }.padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(t.title.ifBlank { shortUrl(t.url) }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                                Text(shortUrl(t.url), maxLines = 1, overflow = TextOverflow.Ellipsis, color = BMuted, fontSize = 12.sp)
                            }
                            IconButton(onClick = { closeTab(i); if (tabs.isEmpty()) onClose() }) {
                                Icon(Icons.Filled.Close, "قفل", tint = BMuted)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { addTab(HOME); onClose() }) {
                    Icon(Icons.Filled.Add, null, tint = BInk); Text(" تاب جديدة", color = BInk)
                }
            },
            dismissButton = { TextButton(onClick = onClose) { Text("رجوع", color = BMuted) } },
        )
    }

    companion object {
        const val HOME = "https://www.google.com/"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        /** Drops the WebView marker ("; wv") so sites serve their normal mobile pages. */
        fun mobileUa(ua: String) = ua.replace("; wv)", ")")

        fun shortUrl(u: String) = u.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

        /** Typed text → a link, or a Google search when it isn't one. */
        fun toUrl(input: String): String {
            val t = input.trim()
            if (t.isEmpty()) return HOME
            if (t.startsWith("http://") || t.startsWith("https://")) return t
            if (!t.contains(' ') && t.contains('.') && !t.endsWith('.')) return "https://$t"
            return "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8")
        }

        fun start(ctx: Context, url: String) {
            ctx.startActivity(
                Intent(ctx, BrowserActivity::class.java).putExtra("url", url)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
    }
}
