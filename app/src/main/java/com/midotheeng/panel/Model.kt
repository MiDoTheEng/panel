package com.midotheeng.panel

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID
import kotlin.math.abs

const val AED_PER_USD = 3.6725

/**
 * One survey platform. Balances are kept in the platform's own unit (points, $ …)
 * so they match what its app shows; [perUsd] converts them (0 = not set yet).
 */
data class Platform(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val url: String,
    val unit: String = "$",
    val perUsd: Double = 1.0,
    val minPayout: Double = 0.0,
    val balance: Double = 0.0,
    val note: String = "",
    val hidden: Boolean = false,
    /** Words that identify this platform in other apps' notifications (its app, or emails from it). */
    val match: String = defaultMatch(name),
    /** When a new survey was last spotted (0 = nothing new). */
    val newAt: Long = 0,
    /** Package of the browser to open it in ("" = the default from Settings). */
    val browser: String = "",
) {
    val keywords: List<String> get() = match.split(',', '،').map { it.trim().lowercase() }.filter { it.length >= 3 }

    fun aed(units: Double): Double? = if (perUsd > 0) units / perUsd * AED_PER_USD else null
    val ready get() = minPayout > 0 && balance >= minPayout
    val progress get() = if (minPayout > 0) (balance / minPayout).coerceIn(0.0, 1.0).toFloat() else 0f

    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("url", url); put("unit", unit)
        put("perUsd", perUsd); put("min", minPayout); put("bal", balance)
        put("note", note); put("hidden", hidden); put("match", match); put("newAt", newAt)
        put("browser", browser)
    }

    companion object {
        fun fromJson(o: JSONObject) = Platform(
            id = o.getString("id"), name = o.getString("name"), url = o.optString("url"),
            unit = o.optString("unit", "$"), perUsd = o.optDouble("perUsd", 1.0),
            minPayout = o.optDouble("min", 0.0), balance = o.optDouble("bal", 0.0),
            note = o.optString("note"), hidden = o.optBoolean("hidden", false),
            match = o.optString("match", "").ifBlank { defaultMatch(o.getString("name")) },
            newAt = o.optLong("newAt", 0),
            browser = o.optString("browser", ""),
        )
    }
}

/** Something that changed a balance: a survey earned (+) or a cash-out (−). */
data class Entry(
    val id: String = UUID.randomUUID().toString(),
    val platformId: String,
    val time: Long = System.currentTimeMillis(),
    val amount: Double,
    val minutes: Int = 0,
    val cashout: Boolean = false,
) {
    fun toJson() = JSONObject().apply {
        put("id", id); put("p", platformId); put("t", time); put("a", amount)
        put("m", minutes); put("c", cashout)
    }

    companion object {
        fun fromJson(o: JSONObject) = Entry(
            o.getString("id"), o.getString("p"), o.getLong("t"), o.getDouble("a"),
            o.optInt("m", 0), o.optBoolean("c", false),
        )
    }
}

fun defaultMatch(name: String): String {
    val n = name.trim().lowercase()
    return if (n.isEmpty()) "" else listOf(n.replace(" ", ""), n).distinct().joinToString(", ")
}

data class Reminder(val enabled: Boolean = false, val hour: Int = 20, val minute: Int = 0)

private fun defaults() = listOf(
    Platform(name = "Prolific", url = "https://app.prolific.com/", unit = "$", perUsd = 1.0,
        note = "Academic studies, pay shown upfront — best paying"),
    Platform(name = "YouGov", url = "https://mena.yougov.com/", unit = "pts", perUsd = 0.0,
        note = "Payout minimum and point value are in your account"),
    Platform(name = "Toluna", url = "https://www.toluna.com/", unit = "pts", perUsd = 3000.0, minPayout = 30000.0,
        note = "30,000 pts ≈ \$10 gift card; PayPal cash needs more"),
    Platform(name = "Ipsos iSay", url = "https://www.ipsosisay.com/", unit = "pts", perUsd = 0.0,
        note = "Set point value and payout minimum from the rewards page", match = "ipsos, isay"),
    Platform(name = "Prime Opinion", url = "https://www.primeopinion.com/", unit = "$", perUsd = 1.0, minPayout = 5.0,
        note = "Low payout minimum (≈ AED 18)"),
    Platform(name = "Surveytime", url = "https://surveytime.io/", unit = "$", perUsd = 1.0,
        note = "Pays to PayPal instantly"),
)

object Store {
    private const val PREFS = "panel"
    private val _platforms = MutableStateFlow<List<Platform>>(emptyList())
    val platforms: StateFlow<List<Platform>> = _platforms
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries
    private val _reminder = MutableStateFlow(Reminder())
    val reminder: StateFlow<Reminder> = _reminder
    private val _defaultBrowser = MutableStateFlow("")
    /** Browser package every platform opens in unless it has its own ("" = system choice / platform app). */
    val defaultBrowser: StateFlow<String> = _defaultBrowser
    private val _email = MutableStateFlow("")
    /** Address (or webmail link) for the email shortcut at the top of home. */
    val email: StateFlow<String> = _email
    private var loaded = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        val raw = p.getString("platforms", null)
        _platforms.value = if (raw == null) defaults().also { savePlatforms(ctx, it) } else runCatching {
            JSONArray(raw).let { a -> List(a.length()) { Platform.fromJson(a.getJSONObject(it)) } }
        }.getOrDefault(defaults())
        _entries.value = runCatching {
            JSONArray(p.getString("entries", "[]")).let { a -> List(a.length()) { Entry.fromJson(a.getJSONObject(it)) } }
        }.getOrDefault(emptyList())
        _reminder.value = Reminder(p.getBoolean("rem", false), p.getInt("remH", 20), p.getInt("remM", 0))
        _defaultBrowser.value = p.getString("browser", Browsers.BUILTIN) ?: Browsers.BUILTIN
        _email.value = p.getString("email", "") ?: ""
        if (!p.getBoolean("en1", false)) {
            // v1.5: the app went English — move the old Arabic defaults over too.
            val en = defaults().associateBy { it.name }
            val arabic = Regex("[\\u0600-\\u06FF]")
            val fixed = _platforms.value.map { pl ->
                pl.copy(
                    unit = if (pl.unit == "\u0646\u0642\u0637\u0629") "pts" else pl.unit,
                    note = if (arabic.containsMatchIn(pl.note)) en[pl.name]?.note ?: "" else pl.note,
                )
            }
            _platforms.value = fixed
            savePlatforms(ctx, fixed)
            p.edit().putBoolean("en1", true).apply()
        }
    }

    private fun savePlatforms(ctx: Context, list: List<Platform>) {
        prefs(ctx).edit().putString("platforms", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()).apply()
    }

    private fun saveEntries(ctx: Context, list: List<Entry>) {
        prefs(ctx).edit().putString("entries", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()).apply()
    }

    fun platform(id: String) = _platforms.value.firstOrNull { it.id == id }

    fun upsert(ctx: Context, pl: Platform) {
        val list = _platforms.value.toMutableList()
        val i = list.indexOfFirst { it.id == pl.id }
        if (i >= 0) list[i] = pl else list.add(pl)
        _platforms.value = list
        savePlatforms(ctx, list)
    }

    fun deletePlatform(ctx: Context, id: String) {
        _platforms.value = _platforms.value.filterNot { it.id == id }.also { savePlatforms(ctx, it) }
        _entries.value = _entries.value.filterNot { it.platformId == id }.also { saveEntries(ctx, it) }
    }

    /** Records a survey (or a cash-out) and moves the balance. Returns true if it just reached the payout line. */
    fun add(ctx: Context, e: Entry): Boolean {
        val pl = platform(e.platformId) ?: return false
        val delta = if (e.cashout) -abs(e.amount) else abs(e.amount)
        val updated = pl.copy(balance = (pl.balance + delta).coerceAtLeast(0.0))
        upsert(ctx, updated)
        _entries.value = (listOf(e) + _entries.value).also { saveEntries(ctx, it) }
        return !pl.ready && updated.ready
    }

    fun deleteEntry(ctx: Context, e: Entry) {
        val pl = platform(e.platformId)
        if (pl != null) {
            val undo = if (e.cashout) abs(e.amount) else -abs(e.amount)
            upsert(ctx, pl.copy(balance = (pl.balance + undo).coerceAtLeast(0.0)))
        }
        _entries.value = _entries.value.filterNot { it.id == e.id }.also { saveEntries(ctx, it) }
    }

    fun markNew(ctx: Context, id: String) {
        platform(id)?.let { upsert(ctx, it.copy(newAt = System.currentTimeMillis())) }
    }

    fun clearNew(ctx: Context, id: String) {
        platform(id)?.takeIf { it.newAt > 0 }?.let { upsert(ctx, it.copy(newAt = 0)) }
    }

    fun setDefaultBrowser(ctx: Context, pkg: String) {
        _defaultBrowser.value = pkg
        prefs(ctx).edit().putString("browser", pkg).apply()
    }

    fun setEmail(ctx: Context, v: String) {
        _email.value = v.trim()
        prefs(ctx).edit().putString("email", v.trim()).apply()
    }

    fun setReminder(ctx: Context, r: Reminder) {
        _reminder.value = r
        prefs(ctx).edit().putBoolean("rem", r.enabled).putInt("remH", r.hour).putInt("remM", r.minute).apply()
    }
}

/** Numbers for the top of the home screen and each platform page. */
data class Stats(
    val week: Double, val month: Double, val total: Double,
    val minutes: Int, val timedAed: Double, val count: Int,
) {
    /** AED per hour, from the surveys that have a time logged. */
    val perHour: Double? get() = if (minutes >= 5) timedAed / minutes * 60 else null
}

fun stats(entries: List<Entry>, platforms: List<Platform>, onlyId: String? = null): Stats {
    val byId = platforms.associateBy { it.id }
    val now = Calendar.getInstance()
    val weekStart = (now.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, -6)
    }.timeInMillis
    val monthStart = (now.clone() as Calendar).apply {
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    var w = 0.0; var m = 0.0; var t = 0.0; var timed = 0.0; var mins = 0; var n = 0
    for (e in entries) {
        if (e.cashout) continue
        if (onlyId != null && e.platformId != onlyId) continue
        val aed = byId[e.platformId]?.aed(e.amount) ?: continue
        t += aed; n++
        if (e.minutes > 0) { mins += e.minutes; timed += aed }
        if (e.time >= weekStart) w += aed
        if (e.time >= monthStart) m += aed
    }
    return Stats(w, m, t, mins, timed, n)
}
