package com.nropvox

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class JavStreamPlugin : Plugin() {
    override fun load(context: Context) {
        JavStreamSources.useMyPikPakPreferences(context.getSharedPreferences(MYPIKPAK_PREF_FILE, Context.MODE_PRIVATE), context.cacheDir)
        registerMainAPI(JavStream())
    }
}
