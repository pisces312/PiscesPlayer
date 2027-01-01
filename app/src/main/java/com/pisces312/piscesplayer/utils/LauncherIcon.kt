package com.pisces312.piscesplayer.utils

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import com.pisces312.piscesplayer.MainActivity
import com.pisces312.piscesplayer.R

internal enum class LauncherIcon(
    private val alias: String,
    @StringRes val labelRes: Int,
    @ColorRes val backgroundRes: Int? = null,
) {
    RAINBOW("LauncherRainbow", R.string.launcher_icon_rainbow),
    ELECTRIC_BLUE("LauncherElectricBlue", R.string.launcher_icon_electric_blue, R.color.launcher_electric_blue),
    DEEP_PURPLE("LauncherDeepPurple", R.string.launcher_icon_deep_purple, R.color.launcher_deep_purple);

    fun component(context: Context): ComponentName =
        ComponentName(context.packageName, MainActivity::class.java.name.substringBeforeLast('.') + "." + alias)

    companion object {
        fun current(context: Context): LauncherIcon = entries.firstOrNull { icon ->
            context.packageManager.getComponentEnabledSetting(icon.component(context)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } ?: RAINBOW

        fun apply(context: Context, selected: LauncherIcon) {
            val packageManager = context.packageManager
            val flags = PackageManager.DONT_KILL_APP
            val changes = entries.sortedBy { it != selected }.mapNotNull { icon ->
                val component = icon.component(context)
                val previous = packageManager.getComponentEnabledSetting(component)
                val desired = when {
                    (icon == selected) == (icon == RAINBOW) -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                    icon == selected -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    else -> PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
                if (previous == desired) null else Change(component, previous, desired)
            }
            if (changes.isEmpty()) return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.setComponentEnabledSettings(changes.map { change ->
                    PackageManager.ComponentEnabledSetting(change.component, change.desired, flags)
                })
            } else {
                // Enable the new icon before disabling the old one on Android 10–12L.
                var applied = 0
                try {
                    changes.forEach { change ->
                        packageManager.setComponentEnabledSetting(change.component, change.desired, flags)
                        applied++
                    }
                } catch (error: RuntimeException) {
                    changes.take(applied).asReversed().forEach { change ->
                        try {
                            packageManager.setComponentEnabledSetting(change.component, change.previous, flags)
                        } catch (rollbackError: RuntimeException) {
                            error.addSuppressed(rollbackError)
                        }
                    }
                    throw error
                }
            }
        }

        private data class Change(val component: ComponentName, val previous: Int, val desired: Int)
    }
}
