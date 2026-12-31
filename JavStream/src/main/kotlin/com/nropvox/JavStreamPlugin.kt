package com.nropvox

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import com.lagradost.cloudstream3.MainActivity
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
        openSettings = { ctx -> pickCatalog(ctx, prefs) }
    }

    private fun pickCatalog(context: Context, prefs: SharedPreferences) {
        val catalogs = JavStreamCatalog.values()
        val current = JavStreamCatalog.of(prefs.getString(JAVSTREAM_CATALOG_PREF, null))
        AlertDialog.Builder(context)
            .setTitle("Catalog")
            .setSingleChoiceItems(catalogs.map { it.title }.toTypedArray(), current.ordinal) { dialog, index ->
                prefs.edit().putString(JAVSTREAM_CATALOG_PREF, catalogs[index].name).apply()
                dialog.dismiss()
                // The home page would otherwise keep the old catalog's rows until the app restarts.
                if (catalogs[index] != current) MainActivity.reloadHomeEvent.invoke(true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
