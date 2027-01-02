package com.nropvox

import android.content.Context
import android.content.SharedPreferences
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class JavStreamPlugin : Plugin() {
    companion object {
        /**
         * This plugin's settings for Cloudstream Desktop's web UI, which can't show the Android dialog: one entry per
         * preference key (string, secret, boolean, int or choice). Android ignores it.
         */
        const val SETTINGS_SCHEMA = """[
            {"file": "$JAVSTREAM_PREF_FILE", "key": "$JAVSTREAM_CATALOG_PREF", "type": "choice", "label": "Catalog",
             "help": "The site the home page and search come from. Playback uses every source either way.",
             "default": "SEXTB", "options": [{"value": "SEXTB", "label": "SexTB"}, {"value": "MISSAV", "label": "MissAV"},
             {"value": "SUPJAV", "label": "SupJav"}, {"value": "JAVTIFUL", "label": "Javtiful"}]}
        ]"""
    }

    override fun load(context: Context) {
        JavStreamSources.useMyPikPakPreferences(context.getSharedPreferences(MYPIKPAK_PREF_FILE, Context.MODE_PRIVATE), context.cacheDir)
        val prefs = context.getSharedPreferences(JAVSTREAM_PREF_FILE, Context.MODE_PRIVATE)
        registerMainAPI(JavStream(prefs))
        openSettings = { ctx -> JavStreamCatalogDialog.show(ctx, prefs) }
    }
}
