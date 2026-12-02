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
import org.json.JSONObject
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.URLEncoder

private val BInk = Color(0xFF16181D)
private val BPaper = Color(0xFFF4F1EA)
private val BBar = Color(0xFFFFFFFF)
private val BEmber = Color(0xFFE8553A)
private val BMuted = Color(0xFF6E6A63)
private val BLine = Color(0xFFE2DDD2)

/** One open tab: its WebView plus the bits the UI shows. */
class Tab(val web: WebView, var pid: String? = null, var label: String = "") {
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

        // Tabs come back as you left them: [{u: url, p: platform id, l: label}]
        prefs().getString("tabs", null)?.let { raw ->
            runCatching {
                val a = JSONArray(raw)
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i)
                    if (o != null) addTab(o.getString("u"), select = false, pid = o.optString("p").ifBlank { null }, label = o.optString("l"))
                    else a.optString(i).takeIf { it.startsWith("http") }?.let { addTab(it, select = false) }
                }
            }
        }
        current = prefs().getInt("current", 0).coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
        handle(intent)
        if (tabs.isEmpty()) addTab(HOME)
        BrowserState.tabs.value = tabs.size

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

    /**
     * Opens the link it was started with. A platform (or the email shortcut) always goes back to
     * its own tab, page and all; a new one gets its tab right after the last platform tab.
     */
    private fun handle(i: Intent?) {
        if (i == null) return
        val url = i.dataString ?: i.getStringExtra("url") ?: return
        val pid = i.getStringExtra("pid")
        val label = i.getStringExtra("label").orEmpty()
        if (pid != null) {
            val mine = tabs.indexOfFirst { it.pid == pid }
            if (mine >= 0) { tabs[mine].label = label.ifBlank { tabs[mine].label }; select(mine); return }
            val after = tabs.indexOfLast { it.pid != null }
            addTab(url, at = if (after >= 0) after + 1 else tabs.size, pid = pid, label = label)
            return
        }
        val host = Uri.parse(url).host?.removePrefix("www.")
        val same = tabs.indexOfFirst { host != null && Uri.parse(it.url).host?.removePrefix("www.") == host }
        if (same >= 0) select(same) else addTab(url)
    }

    /** Back to Panel's home, leaving every tab exactly where it is. */
    private fun toPanel() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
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
                BrowserState.tabs.value = tabs.size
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
                Toast.makeText(this, "Downloading: $name", Toast.LENGTH_SHORT).show()
            }.onFailure {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }
        }
        return web to tab
    }

    private fun refresh(t: Tab) {
        t.canBack = t.web.canGoBack(); t.canForward = t.web.canGoForward()
    }

    private fun addTab(url: String, select: Boolean = true, at: Int = tabs.size, pid: String? = null, label: String = "") {
        val (_, t) = newWeb()
        t.pid = pid; t.label = label
        val idx = at.coerceIn(0, tabs.size)
        tabs.add(idx, t)
        t.url = url
        t.web.loadUrl(url)
        if (select) select(idx) else t.web.onPause()
        BrowserState.tabs.value = tabs.size
    }

    private fun select(i: Int) {
        if (i !in tabs.indices) return
        tabs.forEachIndexed { j, t -> if (j == i) t.web.onResume() else t.web.onPause() }
        current = i
    }

    private fun closeTab(i: Int) {
        if (i !in tabs.indices) return
        val t = tabs.removeAt(i)
        BrowserState.tabs.value = tabs.size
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
            .putString("tabs", JSONArray().apply {
                tabs.filter { it.url.startsWith("http") }.forEach { t ->
                    put(JSONObject().put("u", t.url).put("p", t.pid ?: "").put("l", t.label))
                }
            }.toString())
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
                else -> toPanel()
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
                    Icon(if (tab.progress < 100) Icons.Filled.Close else Icons.Filled.Refresh, "Reload", tint = BInk)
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
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = if (tab.canBack) BInk else BLine)
                }
                IconButton(onClick = { tab.web.goForward() }, enabled = tab.canForward) {
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, "Forward", tint = if (tab.canForward) BInk else BLine)
                }
                // Clear way back to the survey list — the browser stays open behind it.
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(BEmber).clickable { toPanel() }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Home, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Surveys", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                // Tab counter
                Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).clickable { showTabs = !showTabs },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(24.dp).clip(RoundedCornerShape(6.dp))
                            .background(if (showTabs) BInk else Color.Transparent)
                            .border(2.dp, BInk, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center,
                    ) { Text("${tabs.size}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (showTabs) BBar else BInk) }
                    if (showTabs) TabsPopup(onClose = { showTabs = false })
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = BInk) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("New tab") }, onClick = { menu = false; addTab(HOME) })
                        DropdownMenuItem(
                            text = { Text("Desktop site") },
                            trailingIcon = { Checkbox(checked = tab.desktop, onCheckedChange = null) },
                            onClick = { menu = false; setDesktop(tab, !tab.desktop) },
                        )
                        DropdownMenuItem(text = { Text("Copy link") }, onClick = {
                            menu = false
                            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", tab.url))
                            Toast.makeText(this@BrowserActivity, "Copied", Toast.LENGTH_SHORT).show()
                        })
                        DropdownMenuItem(text = { Text("Share") }, onClick = {
                            menu = false
                            startActivity(Intent.createChooser(
                                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, tab.url), null,
                            ))
                        })
                        DropdownMenuItem(text = { Text("Open in another browser") }, onClick = {
                            menu = false
                            runCatching {
                                startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(tab.url)), null))
                            }
                        })
                        DropdownMenuItem(text = { Text("Downloads") }, onClick = {
                            menu = false
                            runCatching { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
                        })
                        DropdownMenuItem(text = { Text("Close tab") }, onClick = { menu = false; closeTab(current) })
                    }
                }
            }
        }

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

    /** The tab list: a card that rises from the tab button, not a dialog in the middle. */
    @Composable
    private fun TabsPopup(onClose: () -> Unit) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val margin = with(density) { 8.dp.roundToPx() }
        val list = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))
        Popup(
            popupPositionProvider = remember { AboveAnchor(margin) },
            onDismissRequest = onClose,
            properties = PopupProperties(focusable = true),
        ) {
            Column(
                Modifier.width(300.dp).shadow(18.dp, RoundedCornerShape(20.dp))
                    .clip(RoundedCornerShape(20.dp)).background(BBar).padding(10.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Tabs (${tabs.size})", fontWeight = FontWeight.Bold, color = BInk, modifier = Modifier.weight(1f))
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(BInk).clickable { addTab(HOME); onClose() }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Add, null, tint = BBar, modifier = Modifier.size(16.dp))
                        Text(" New tab", color = BBar, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                LazyColumn(state = list, modifier = Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(tabs, key = { _, t -> t.hashCode() }) { i, t ->
                        val on = i == current
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(if (on) BPaper else Color.Transparent)
                                .border(1.dp, if (on) BInk else BLine, RoundedCornerShape(14.dp))
                                .clickable { select(i); onClose() }.padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (t.pid != null) Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(BEmber))
                            if (t.pid != null) Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    t.label.ifBlank { t.title.ifBlank { shortUrl(t.url) } },
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, color = BInk,
                                )
                                Text(shortUrl(t.url), maxLines = 1, overflow = TextOverflow.Ellipsis, color = BMuted, fontSize = 12.sp)
                            }
                            IconButton(onClick = { closeTab(i); if (tabs.isEmpty()) onClose() }) {
                                Icon(Icons.Filled.Close, "Close", tint = BMuted)
                            }
                        }
                    }
                }
            }
        }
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

        /** Opens [url] (in its own tab when [pid] is given), or just brings the browser back when url is null. */
        fun start(ctx: Context, url: String?, pid: String? = null, label: String = "") {
            val i = Intent(ctx, BrowserActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (ctx !is android.app.Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (url != null) i.putExtra("url", url)
            if (pid != null) i.putExtra("pid", pid)
            if (label.isNotBlank()) i.putExtra("label", label)
            ctx.startActivity(i)
        }

        /** Tabs left open last time (for Panel's home shortcut before the browser is opened). */
        fun savedCount(ctx: Context): Int = runCatching {
            JSONArray(ctx.getSharedPreferences("browser", Context.MODE_PRIVATE).getString("tabs", "[]")).length()
        }.getOrDefault(0)
    }
}

/** Live tab count, shown on Panel's home. */
object BrowserState {
    val tabs = MutableStateFlow(-1)
}

/** Places the tab list just above its button, right edges lined up, kept inside the screen. */
private class AboveAnchor(private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val x = (anchorBounds.right - popupContentSize.width)
            .coerceAtMost(windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)
        val y = (anchorBounds.top - popupContentSize.height - margin).coerceAtLeast(margin)
        return IntOffset(x, y)
    }
}
