package com.midotheeng.panel

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- Look ----------

private val Ink = Color(0xFF16181D)
private val Paper = Color(0xFFF4F1EA)
private val Card = Color(0xFFFFFFFF)
private val Ember = Color(0xFFE8553A)
private val Muted = Color(0xFF6E6A63)
private val Line = Color(0xFFE2DDD2)
private val Good = Color(0xFF2E7D5B)

private val scheme = lightColorScheme(
    primary = Ink, onPrimary = Paper, secondary = Ember, onSecondary = Color.White,
    background = Paper, surface = Card, onSurface = Ink, onBackground = Ink,
    surfaceVariant = Color(0xFFEAE5DA), outline = Color(0xFFD5CFC3),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Store.load(this)
        setContent {
            MaterialTheme(colorScheme = scheme) {
                App()
            }
        }
    }
}

// ---------- Helpers ----------

private fun num(x: Double): String {
    val r = Math.round(x * 100) / 100.0
    return if (r == Math.floor(r)) String.format(Locale.US, "%,d", r.toLong())
    else String.format(Locale.US, "%,.2f", r)
}

private fun money(pl: Platform, x: Double) = if (pl.unit == "$") "$" + num(x) else "${num(x)} ${pl.unit}"
private fun aedText(x: Double) = "AED ${num(x)}"

/** Accepts Arabic digits and commas from any keyboard. */
private fun parse(s: String): Double? {
    val t = buildString {
        for (c in s.trim()) when (c) {
            in '٠'..'٩' -> append('0' + (c - '٠'))
            '٫', '.' -> append('.')
            ',', '٬', ' ' -> {}
            else -> append(c)
        }
    }
    return t.toDoubleOrNull()
}

private fun ago(t: Long): String {
    val m = ((System.currentTimeMillis() - t) / 60_000).coerceAtLeast(0)
    return when {
        m < 1 -> "just now"
        m < 60 -> "${m}m ago"
        m < 60 * 24 -> "${m / 60}h ago"
        else -> "${m / (60 * 24)}d ago"
    }
}

private val dateFmt = SimpleDateFormat("d MMM  HH:mm", Locale.US)

// ---------- App ----------

private sealed interface Sheet {
    data class Log(val pl: Platform, val cashout: Boolean) : Sheet
    data class Edit(val pl: Platform, val isNew: Boolean) : Sheet
}

@Composable
private fun App() {
    val ctx = LocalContext.current
    val platforms by Store.platforms.collectAsStateWithLifecycle()
    val entries by Store.entries.collectAsStateWithLifecycle()
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }

    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val p = ctx.getSharedPreferences("panel", Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !p.getBoolean("askedNotif", false)) {
            p.edit().putBoolean("askedNotif", true).apply()
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    BackHandler(enabled = openId != null || settings) { openId = null; settings = false }

    Surface(color = Paper, modifier = Modifier.fillMaxSize()) {
        val current = openId?.let { id -> platforms.firstOrNull { it.id == id } }
        when {
            settings -> SettingsScreen(onBack = { settings = false })
            current != null -> DetailScreen(
                pl = current, entries = entries, platforms = platforms,
                onBack = { openId = null },
                onLog = { sheet = Sheet.Log(current, false) },
                onCashout = { sheet = Sheet.Log(current, true) },
                onEdit = { sheet = Sheet.Edit(current, false) },
            )
            else -> HomeScreen(
                platforms = platforms, entries = entries,
                onOpen = { openId = it.id },
                onLog = { sheet = Sheet.Log(it, false) },
                onAdd = { sheet = Sheet.Edit(Platform(name = "", url = "https://"), true) },
                onSettings = { settings = true },
            )
        }
    }

    when (val s = sheet) {
        is Sheet.Log -> LogDialog(s.pl, s.cashout, onDone = { sheet = null })
        is Sheet.Edit -> EditDialog(s.pl, s.isNew, onDone = { deleted ->
            sheet = null
            if (deleted) openId = null
        })
        null -> {}
    }
}

// ---------- Home ----------

@Composable
private fun HomeScreen(
    platforms: List<Platform>, entries: List<Entry>,
    onOpen: (Platform) -> Unit, onLog: (Platform) -> Unit, onAdd: () -> Unit, onSettings: () -> Unit,
) {
    val ctx = LocalContext.current
    var showHidden by rememberSaveable { mutableStateOf(false) }
    val visible = platforms.filterNot { it.hidden }
    val hidden = platforms.filter { it.hidden }
    val st = remember(entries, platforms) { stats(entries, platforms) }
    val balanceAed = visible.sumOf { it.aed(it.balance) ?: 0.0 }
    val unpriced = visible.count { it.perUsd <= 0 && it.balance > 0 }
    val sorted = visible.sortedWith(compareByDescending<Platform> { it.ready }.thenByDescending { it.newAt })

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = WindowInsets.systemBars.asPaddingValues().let {
            PaddingValues(start = 16.dp, end = 16.dp, top = it.calculateTopPadding() + 12.dp, bottom = it.calculateBottomPadding() + 24.dp)
        },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Panel", fontSize = 28.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings", tint = Ink) }
            }
        }
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Ink).padding(20.dp),
            ) {
                Text("Balance across all platforms", color = Paper.copy(alpha = 0.7f), fontSize = 13.sp)
                Text("≈ " + aedText(balanceAed), color = Paper, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                if (unpriced > 0) Text(
                    "$unpriced platform(s) not counted until you set the point value",
                    color = Ember, fontSize = 12.sp,
                )
                // Every platform with its balance underneath, three to a row.
                if (visible.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = Paper.copy(alpha = 0.15f))
                    Spacer(Modifier.height(12.dp))
                    visible.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                            row.forEach { pl ->
                                Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onOpen(pl) }.padding(end = 6.dp)) {
                                    Text(pl.name, color = Paper.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        money(pl, pl.balance), color = if (pl.ready) Color(0xFF7FD4A8) else Paper,
                                        fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    pl.aed(pl.balance)?.let {
                                        Text("≈ " + aedText(it), color = Paper.copy(alpha = 0.5f), fontSize = 11.sp, maxLines = 1)
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    HorizontalDivider(color = Paper.copy(alpha = 0.15f))
                }
                Spacer(Modifier.height(16.dp))
                Row {
                    Figure("Last 7 days", aedText(st.week), Modifier.weight(1f))
                    Figure("This month", aedText(st.month), Modifier.weight(1f))
                    Figure("Per hour", st.perHour?.let { aedText(it) } ?: "—", Modifier.weight(1f))
                }
            }
        }
        item { Shortcuts() }
        item { BrowserButton() }
        items(sorted, key = { it.id }) { pl ->
            PlatformCard(pl, onClick = { onOpen(pl) }, onOpenSite = { Browsers.open(ctx, pl) }, onLog = { onLog(pl) })
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onAdd) { Text("+ New platform", color = Ink) }
                if (hidden.isNotEmpty()) TextButton(onClick = { showHidden = !showHidden }) {
                    Text(if (showHidden) "Hide hidden" else "Hidden (${hidden.size})", color = Muted)
                }
            }
        }
        if (showHidden) items(hidden, key = { it.id }) { pl ->
            PlatformCard(pl, onClick = { onOpen(pl) }, onOpenSite = { Browsers.open(ctx, pl) }, onLog = { onLog(pl) })
        }
    }
}

/** Top of home: your inbox (where invites land) and the browser with its tabs as you left them. */
@Composable
private fun Shortcuts() {
    val ctx = LocalContext.current
    val email by Store.email.collectAsStateWithLifecycle()
    val live by BrowserState.tabs.collectAsStateWithLifecycle()
    val tabs = if (live >= 0) live else remember { BrowserActivity.savedCount(ctx) }
    var editing by remember { mutableStateOf(false) }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile(
            icon = Icons.Filled.Email, title = "Email",
            sub = email.ifBlank { "Add your email" },
            modifier = Modifier.weight(1.4f),
            onClick = { if (email.isBlank()) editing = true else Browsers.openEmail(ctx, email) },
            onEdit = if (email.isBlank()) null else ({ editing = true }),
        )
        Tile(
            icon = Icons.Filled.Search, title = "Browser",
            sub = if (tabs > 0) "$tabs tab" + (if (tabs == 1) "" else "s") + " open" else "Open",
            modifier = Modifier.weight(1f),
            onClick = { BrowserActivity.start(ctx, if (tabs > 0) null else BrowserActivity.HOME) },
        )
    }

    if (editing) {
        var v by remember { mutableStateOf(email) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Email shortcut") },
            text = {
                OutlinedTextField(
                    value = v, onValueChange = { v = it }, singleLine = true,
                    label = { Text("Email address or webmail link") },
                    supportingText = { Text("Gmail, Outlook, Yahoo, iCloud and Proton open their inbox") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Store.setEmail(ctx, v); editing = false
                    if (v.isNotBlank()) Browsers.openEmail(ctx, v.trim())
                }) { Text("Save & open", color = Ink) }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel", color = Muted) } },
        )
    }
}

@Composable
private fun Tile(
    icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String,
    modifier: Modifier, onClick: () -> Unit, onEdit: (() -> Unit)? = null,
) {
    Row(
        modifier.clip(RoundedCornerShape(18.dp)).background(Ember).clickable(onClick = onClick)
            .padding(start = 14.dp, end = if (onEdit != null) 2.dp else 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(sub, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onEdit != null) IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.Edit, "Change email", tint = Color.White, modifier = Modifier.size(18.dp))
        }
    }
}

/** Home-screen button: pick the browser the whole app opens platforms in. */
@Composable
private fun BrowserButton() {
    val ctx = LocalContext.current
    val pkg by Store.defaultBrowser.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    val name = Browsers.label(ctx, pkg)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card)
            .border(1.dp, Line, RoundedCornerShape(16.dp))
            .clickable { picking = true }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Add, null, tint = Ember)
        Spacer(Modifier.width(10.dp))
        Text("Choose browser", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(name ?: "Automatic", color = Muted, fontSize = 13.sp)
    }
    if (picking) BrowserPicker(
        current = pkg,
        firstOption = "Automatic (platform app or phone browser)",
        onPick = { Store.setDefaultBrowser(ctx, it); picking = false },
        onDismiss = { picking = false },
    )
}

@Composable
private fun Figure(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = Paper.copy(alpha = 0.6f), fontSize = 12.sp)
        Text(value, color = Paper, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PlatformCard(pl: Platform, onClick: () -> Unit, onOpenSite: () -> Unit, onLog: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card)
            .border(1.dp, if (pl.ready) Good else Line, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(pl.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                if (pl.note.isNotBlank()) Text(pl.note, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (pl.newAt > 0) Text(
                "New survey • " + ago(pl.newAt), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(50)).background(Ember)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
            if (pl.ready) Text(
                "Ready to cash out", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(Good).padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(money(pl, pl.balance), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text(pl.aed(pl.balance)?.let { "≈ " + aedText(it) } ?: "Set ${pl.unit} value", color = Muted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(8.dp))
        if (pl.minPayout > 0) {
            LinearProgressIndicator(
                progress = { pl.progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                color = if (pl.ready) Good else Ember, trackColor = Line,
            )
            Text(
                if (pl.ready) "Past the payout line (${money(pl, pl.minPayout)})"
                else "${money(pl, pl.minPayout - pl.balance)} to go until payout",
                color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp),
            )
        } else Text("Set the payout minimum with ✎ to track it", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenSite, modifier = Modifier.weight(1f)) { Text("Open", color = Ink) }
            Button(onClick = onLog, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Ink)) {
                Text("+ Survey")
            }
        }
    }
}

// ---------- Platform page ----------

@Composable
private fun DetailScreen(
    pl: Platform, entries: List<Entry>, platforms: List<Platform>,
    onBack: () -> Unit, onLog: () -> Unit, onCashout: () -> Unit, onEdit: () -> Unit,
) {
    val ctx = LocalContext.current
    val mine = remember(entries, pl.id) { entries.filter { it.platformId == pl.id } }
    val st = remember(entries, platforms, pl.id) { stats(entries, platforms, pl.id) }
    var confirm by remember { mutableStateOf<Entry?>(null) }
    val earnedUnits = mine.filterNot { it.cashout }.sumOf { it.amount }
    val paidUnits = mine.filter { it.cashout }.sumOf { it.amount }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = WindowInsets.systemBars.asPaddingValues().let {
            PaddingValues(start = 16.dp, end = 16.dp, top = it.calculateTopPadding() + 4.dp, bottom = it.calculateBottomPadding() + 24.dp)
        },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Ink) }
                Text(pl.name, fontSize = 24.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Edit", tint = Ink) }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Ink).padding(20.dp)) {
                Text("Balance", color = Paper.copy(alpha = 0.7f), fontSize = 13.sp)
                Text(money(pl, pl.balance), color = Paper, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                pl.aed(pl.balance)?.let { Text("≈ " + aedText(it), color = Paper.copy(alpha = 0.8f)) }
                Spacer(Modifier.height(16.dp))
                Row {
                    Figure("Earned", money(pl, earnedUnits), Modifier.weight(1f))
                    Figure("Cashed out", money(pl, paidUnits), Modifier.weight(1f))
                    Figure("Per hour", st.perHour?.let { aedText(it) } ?: "—", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Text("${st.count} surveys • ${st.minutes / 60}h ${st.minutes % 60}m", color = Paper.copy(alpha = 0.6f), fontSize = 12.sp)
            }
        }
        if (pl.note.isNotBlank()) item { Text(pl.note, color = Muted, fontSize = 13.sp) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { Browsers.open(ctx, pl) }, modifier = Modifier.weight(1f)) { Text("Open", color = Ink) }
                OutlinedButton(onClick = onCashout, modifier = Modifier.weight(1f), enabled = pl.balance > 0) {
                    Text("Cash out", color = if (pl.balance > 0) Good else Muted)
                }
                Button(onClick = onLog, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Ink)) {
                    Text("+ Survey")
                }
            }
        }
        item { Text("History", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
        if (mine.isEmpty()) item { Text("Nothing logged yet", color = Muted) }
        items(mine, key = { it.id }) { e ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (e.cashout) "− " else "+ ") + money(pl, e.amount),
                        color = if (e.cashout) Good else Ink, fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        dateFmt.format(Date(e.time)) + when {
                            e.cashout -> "  • cash-out"
                            e.minutes > 0 -> "  • ${e.minutes} min"
                            else -> ""
                        },
                        color = Muted, fontSize = 12.sp,
                    )
                }
                IconButton(onClick = { confirm = e }) { Icon(Icons.Filled.Close, "Delete", tint = Muted) }
            }
        }
    }

    confirm?.let { e ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete this entry?") },
            text = { Text("The balance goes back to what it was before it.") },
            confirmButton = { TextButton(onClick = { Store.deleteEntry(ctx, e); confirm = null }) { Text("Delete", color = Ember) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel", color = Ink) } },
        )
    }
}

// ---------- Dialogs ----------

@Composable
private fun LogDialog(pl: Platform, cashout: Boolean, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var amount by remember { mutableStateOf(if (cashout && pl.balance > 0) num(pl.balance).replace(",", "") else "") }
    var minutes by remember { mutableStateOf("") }
    val a = parse(amount)
    val ok = a != null && a > 0

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (cashout) "Cash out from ${pl.name}" else "Survey on ${pl.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it }, singleLine = true,
                    label = { Text(if (cashout) "Amount cashed out (${pl.unit})" else "Amount earned (${pl.unit})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { a?.let { pl.aed(it) }?.let { Text("≈ " + aedText(it)) } },
                )
                if (!cashout) OutlinedTextField(
                    value = minutes, onValueChange = { minutes = it.filter { c -> c.isDigit() } }, singleLine = true,
                    label = { Text("Minutes taken (optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { Text("Used for your hourly rate") },
                )
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = {
                val mins = parse(minutes)?.toInt() ?: 0
                val reached = Store.add(ctx, Entry(platformId = pl.id, amount = a!!, minutes = mins, cashout = cashout))
                if (reached) Store.platform(pl.id)?.let { Remind.payoutReady(ctx, it) }
                onDone()
            }) { Text("Save", color = if (ok) Ink else Muted) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel", color = Muted) } },
    )
}

@Composable
private fun EditDialog(pl: Platform, isNew: Boolean, onDone: (deleted: Boolean) -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(pl.name) }
    var url by remember { mutableStateOf(pl.url) }
    var unit by remember { mutableStateOf(pl.unit) }
    var rate by remember { mutableStateOf(if (pl.perUsd > 0) num(pl.perUsd).replace(",", "") else "") }
    var min by remember { mutableStateOf(if (pl.minPayout > 0) num(pl.minPayout).replace(",", "") else "") }
    var bal by remember { mutableStateOf(num(pl.balance).replace(",", "")) }
    var note by remember { mutableStateOf(pl.note) }
    var match by remember { mutableStateOf(pl.match) }
    var browser by remember { mutableStateOf(pl.browser) }
    var picking by remember { mutableStateOf(false) }
    val defaultPkg by Store.defaultBrowser.collectAsStateWithLifecycle()
    var hidden by remember { mutableStateOf(pl.hidden) }
    var sureDelete by remember { mutableStateOf(false) }
    val ok = name.isNotBlank() && unit.isNotBlank()

    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text(if (isNew) "New platform" else "Edit ${pl.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Field("Name", name) { name = it }
                Field("Link", url, KeyboardType.Uri) { url = it }
                Field("Unit (\$, pts …)", unit) { unit = it }
                Field("$unit per 1 USD (blank if unknown)", rate, KeyboardType.Decimal) { rate = it }
                Field("Payout minimum ($unit)", min, KeyboardType.Decimal) { min = it }
                Field("Current balance ($unit)", bal, KeyboardType.Decimal) { bal = it }
                Field("Note", note) { note = it }
                Field("Notification keywords (comma-separated)", match) { match = it }
                Choice(
                    "Browser",
                    Browsers.label(ctx, browser)
                        ?: ("Same as default" + (Browsers.label(ctx, defaultPkg)?.let { " ($it)" } ?: "")),
                ) { picking = true }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Hide from home", modifier = Modifier.weight(1f))
                    Switch(checked = hidden, onCheckedChange = { hidden = it })
                }
                if (!isNew) TextButton(onClick = { sureDelete = true }) { Text("Delete platform and its history", color = Ember) }
            }
        },
        confirmButton = {
            TextButton(enabled = ok, onClick = {
                Store.upsert(
                    ctx, pl.copy(
                        name = name.trim(), url = url.trim(), unit = unit.trim(),
                        perUsd = parse(rate)?.takeIf { it > 0 } ?: 0.0,
                        minPayout = parse(min)?.takeIf { it > 0 } ?: 0.0,
                        balance = parse(bal)?.coerceAtLeast(0.0) ?: pl.balance,
                        note = note.trim(), hidden = hidden,
                        match = match.trim().ifBlank { defaultMatch(name) },
                        browser = browser,
                    )
                )
                onDone(false)
            }) { Text("Save", color = if (ok) Ink else Muted) }
        },
        dismissButton = { TextButton(onClick = { onDone(false) }) { Text("Cancel", color = Muted) } },
    )

    if (picking) BrowserPicker(
        current = browser,
        firstOption = "Same as default",
        onPick = { browser = it; picking = false },
        onDismiss = { picking = false },
    )

    if (sureDelete) AlertDialog(
        onDismissRequest = { sureDelete = false },
        title = { Text("Delete ${pl.name}?") },
        text = { Text("The platform and all its history will be deleted.") },
        confirmButton = {
            TextButton(onClick = { Store.deletePlatform(ctx, pl.id); sureDelete = false; onDone(true) }) { Text("Delete", color = Ember) }
        },
        dismissButton = { TextButton(onClick = { sureDelete = false }) { Text("Cancel", color = Ink) } },
    )
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = type), modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Choice(label: String, value: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).border(1.dp, Color(0xFFD5CFC3), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label, color = Muted, fontSize = 12.sp)
        Text(value, fontSize = 16.sp)
    }
}

/** List of installed browsers. "" = [firstOption] (no specific browser). */
@Composable
private fun BrowserPicker(current: String, firstOption: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val list = remember { Browsers.installed(ctx) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open in") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (listOf(Browser("", firstOption), Browser(Browsers.BUILTIN, "Panel browser (built in)")) + list).forEach { b ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(b.pkg) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = b.pkg == current, onClick = { onPick(b.pkg) })
                        Text(b.label, fontSize = 16.sp)
                    }
                }
                if (list.isEmpty()) Text("No browsers found", color = Muted)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } },
    )
}

// ---------- Settings ----------

@Composable
private fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val r by Store.reminder.collectAsStateWithLifecycle()
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    fun set(n: Reminder) {
        Store.setReminder(ctx, n)
        Remind.schedule(ctx)
    }

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Ink) }
            Text("Settings", fontSize = 24.sp, fontWeight = FontWeight.Black)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Daily reminder", fontWeight = FontWeight.Bold)
                    Text("One notification a day to check your platforms", color = Muted, fontSize = 12.sp)
                }
                Switch(checked = r.enabled, onCheckedChange = {
                    if (it && Build.VERSION.SDK_INT >= 33) perm.launch(Manifest.permission.POST_NOTIFICATIONS)
                    set(r.copy(enabled = it))
                })
            }
            if (r.enabled) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { set(r.copy(hour = (r.hour + 23) % 24)) }) { Text("−", color = Ink) }
                    Text(
                        String.format(Locale.US, "%02d:%02d", r.hour, r.minute),
                        fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    OutlinedButton(onClick = { set(r.copy(hour = (r.hour + 1) % 24)) }) { Text("+", color = Ink) }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { set(r.copy(minute = if (r.minute == 0) 30 else 0)) }) { Text(":00 / :30", color = Muted) }
                }
            }
        }
        var icon by remember { mutableStateOf(AppIcon.current(ctx)) }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card).padding(16.dp)) {
            Text("App icon colour", fontWeight = FontWeight.Bold)
            Text(
                "Changes Panel's icon on your home screen and app drawer. The launcher can take a few seconds to update.",
                color = Muted, fontSize = 12.sp,
            )
            Spacer(Modifier.height(12.dp))
            AppIcon.all.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    row.forEach { c ->
                        val on = c.key == icon
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp)) {
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(c.color)
                                    .border(3.dp, if (on) Ember.copy(alpha = if (c.key == "ember") 0f else 1f) else Color.Transparent, RoundedCornerShape(14.dp))
                                    .clickable {
                                        if (!on) {
                                            AppIcon.set(ctx, c.key); icon = c.key
                                            Toast.makeText(ctx, "Icon changed to ${c.name}", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) { if (on) Text("✓", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
                            Text(c.name, fontSize = 11.sp, color = if (on) Ink else Muted, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }
        val defaultPkg by Store.defaultBrowser.collectAsStateWithLifecycle()
        var pickDefault by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card).padding(16.dp)) {
            Text("Default browser", fontWeight = FontWeight.Bold)
            Text(
                "Every platform opens here unless you pick another browser for it with ✎. " +
                    "With a browser picked, links open there even if the platform's app is installed.",
                color = Muted, fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            Choice("Open in", Browsers.label(ctx, defaultPkg) ?: "Automatic (platform app or phone browser)") { pickDefault = true }
        }
        if (pickDefault) BrowserPicker(
            current = defaultPkg,
            firstOption = "Automatic (platform app or phone browser)",
            onPick = { Store.setDefaultBrowser(ctx, it); pickDefault = false },
            onDismiss = { pickDefault = false },
        )
        var watching by remember { mutableStateOf(Watcher.isEnabled(ctx)) }
        androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
            watching = Watcher.isEnabled(ctx)
            onPauseOrDispose {}
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card).padding(16.dp)) {
            Text("New survey alerts", fontWeight = FontWeight.Bold)
            Text(
                "Panel watches notifications from the platforms' apps and their emails (Gmail, Outlook …) and marks the platform \"New survey\". " +
                    "When an invite arrives by email, you get an alert that opens the platform straight away.",
                color = Muted, fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            if (watching) Text("On ✓", color = Good, fontWeight = FontWeight.Bold)
            else Button(
                onClick = {
                    runCatching {
                        ctx.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Ink),
            ) { Text("Turn on — choose Panel and allow") }
        }
        Text(
            "Everything is stored on this phone only. Nothing runs in the background or uses data — " +
                "Android wakes the alert watcher only when a notification arrives, and the reminder is one alarm a day.",
            color = Muted, fontSize = 12.sp,
        )
    }
}
