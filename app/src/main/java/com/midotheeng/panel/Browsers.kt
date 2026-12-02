package com.midotheeng.panel

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast

data class Browser(val pkg: String, val label: String)

object Browsers {
    /** Special "package" meaning Panel's own browser. */
    const val BUILTIN = "builtin"

    /** Every installed app that can open a web link (Chrome, Firefox, Samsung Internet, Edge …). */
    @Suppress("DEPRECATION")
    fun installed(ctx: Context): List<Browser> {
        val pm = ctx.packageManager
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        return pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != ctx.packageName }
            .distinctBy { it.first }
            .map { Browser(it.first, it.second) }
            .sortedBy { it.label.lowercase() }
    }

    fun label(ctx: Context, pkg: String): String? =
        if (pkg.isBlank()) null
        else if (pkg == BUILTIN) "Panel browser"
        else runCatching {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrNull()

    /** The browser this platform opens in: its own pick, else the default from Settings, else "" (system choice). */
    fun forPlatform(pl: Platform) = pl.browser.ifBlank { Store.defaultBrowser.value }

    /** Webmail for an address (gmail.com → Gmail …); a pasted link is used as it is. */
    fun webmail(input: String): String {
        val t = input.trim()
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        val domain = t.substringAfter('@', "").lowercase()
        return when {
            domain in setOf("gmail.com", "googlemail.com") -> "https://mail.google.com/mail/u/?authuser=" + Uri.encode(t)
            domain.startsWith("outlook.") || domain.startsWith("hotmail.") || domain.startsWith("live.") || domain == "msn.com" ->
                "https://outlook.live.com/mail/"
            domain.startsWith("yahoo.") || domain.startsWith("ymail.") -> "https://mail.yahoo.com/"
            domain in setOf("icloud.com", "me.com", "mac.com") -> "https://www.icloud.com/mail"
            domain.startsWith("proton") || domain == "pm.me" -> "https://mail.proton.me/"
            else -> "https://mail.google.com/"
        }
    }

    /** The email shortcut: the inbox, in its own tab, in the default browser. */
    fun openEmail(ctx: Context, address: String) {
        val url = webmail(address)
        val pkg = Store.defaultBrowser.value
        if (pkg == BUILTIN) { BrowserActivity.start(ctx, url, pid = "email", label = "Email"); return }
        runCatching {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (pkg.isNotBlank()) i.setPackage(pkg)
            ctx.startActivity(i)
        }.onFailure { Toast.makeText(ctx, "Couldn't open the link", Toast.LENGTH_SHORT).show() }
    }

    fun open(ctx: Context, pl: Platform) {
        Store.clearNew(ctx, pl.id)
        val uri = Uri.parse(pl.url)
        val pkg = forPlatform(pl)
        if (pkg == BUILTIN) { BrowserActivity.start(ctx, pl.url, pid = pl.id, label = pl.name); return }
        fun go(p: String?): Boolean = runCatching {
            val i = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!p.isNullOrBlank()) i.setPackage(p)
            ctx.startActivity(i)
        }.isSuccess
        // A picked browser that was uninstalled falls back to the system's choice.
        if (!go(pkg) && !(pkg.isNotBlank() && go(null))) {
            Toast.makeText(ctx, "Couldn't open the link", Toast.LENGTH_SHORT).show()
        }
    }
}
