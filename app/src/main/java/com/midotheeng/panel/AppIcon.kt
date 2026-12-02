package com.midotheeng.panel

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.Color

/** The launcher icon colours. Each is an <activity-alias>; exactly one is switched on. */
data class IconColor(val key: String, val name: String, val color: Color)

object AppIcon {
    val all = listOf(
        IconColor("ink", "Ink", Color(0xFF16181D)),
        IconColor("ember", "Ember", Color(0xFFE8553A)),
        IconColor("green", "Green", Color(0xFF2E7D5B)),
        IconColor("blue", "Blue", Color(0xFF2F5BD3)),
        IconColor("purple", "Purple", Color(0xFF6B4FBB)),
        IconColor("pink", "Pink", Color(0xFFD6457A)),
        IconColor("teal", "Teal", Color(0xFF138A8A)),
        IconColor("gold", "Gold", Color(0xFFC99A2E)),
    )

    fun current(ctx: Context): String =
        ctx.getSharedPreferences("panel", Context.MODE_PRIVATE).getString("icon", "ink") ?: "ink"

    fun set(ctx: Context, key: String) {
        val pm = ctx.packageManager
        // Turn the new one on first, so the app never has zero launcher icons.
        pm.setComponentEnabledSetting(
            ComponentName(ctx, "${ctx.packageName}.Icon_$key"),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP,
        )
        all.filter { it.key != key }.forEach {
            pm.setComponentEnabledSetting(
                ComponentName(ctx, "${ctx.packageName}.Icon_${it.key}"),
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP,
            )
        }
        ctx.getSharedPreferences("panel", Context.MODE_PRIVATE).edit().putString("icon", key).apply()
    }
}
