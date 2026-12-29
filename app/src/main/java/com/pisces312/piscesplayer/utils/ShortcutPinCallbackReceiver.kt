package com.pisces312.piscesplayer.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ShortcutPinCallbackReceiver : BroadcastReceiver() {
    @Inject lateinit var appShortcutManager: AppShortcutManager

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_PINNED) return
        val result = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                appShortcutManager.refreshHomePins()
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val ACTION_PINNED = "com.pisces312.piscesplayer.action.HOME_SHORTCUT_PINNED"
    }
}
