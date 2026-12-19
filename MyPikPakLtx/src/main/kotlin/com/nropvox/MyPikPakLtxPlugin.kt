package com.nropvox

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class MyPikPakLtxPlugin : Plugin() {
    companion object {
        /**
         * Settings for Cloudstream Desktop's web UI, which can't show the Android sheet. Android ignores it. The file and
         * keys are the MyPikPak plugin's, so setting them in either plugin configures both.
         */
        const val SETTINGS_SCHEMA = """[
            {"file": "$MYPIKPAK_PREF_FILE", "key": "$MYPIKPAK_KEY_PREF", "type": "secret", "label": "mypikpak-proxy API key",
             "help": "The Worker's API_KEY. Shared with the 98Tang PikPak plugin. Leave it empty to use the key the plugin was built with, if any."},
            {"file": "$MYPIKPAK_PREF_FILE", "key": "$MYPIKPAK_URL_PREF", "type": "string", "label": "mypikpak-proxy URL",
             "help": "Address of your mypikpak-proxy Cloudflare Worker. Shared with the 98Tang PikPak plugin. Leave it empty for the default.",
             "default": "$MYPIKPAK_DEFAULT_PROXY"}
        ]"""
    }

    override fun load(context: Context) {
        val pref = context.getSharedPreferences(MYPIKPAK_PREF_FILE, Context.MODE_PRIVATE)
        registerMainAPI(MyPikPakLtx(pref))

        openSettings = { ctx ->
            val activity = ctx as AppCompatActivity
            if (!activity.isFinishing && !activity.isDestroyed) {
                PluginSettingsSheet(
                    this, "MyPikPak LTX", settings(pref),
                    "Stored on this device only, and shared with the 98Tang PikPak plugin. Changes apply to the next request.",
                ).show(activity.supportFragmentManager, "mypikpak_ltx_settings")
            }
        }
    }

    private fun proxyOf(pref: SharedPreferences) =
        pref.getString(MYPIKPAK_URL_PREF, "").orEmpty().trim().trimEnd('/').ifBlank { MYPIKPAK_DEFAULT_PROXY }

    private fun settings(pref: SharedPreferences) = listOf(
        SettingSection(
            "mypikpak-proxy",
            listOf(
                SettingField(
                    kind = SettingField.Kind.SECRET,
                    title = "API key",
                    subtitle = "the Worker's API_KEY",
                    description = "Every request to the proxy carries this key. " +
                        if (BuildConfig.MYPIKPAK_KEY.isNotBlank()) "Leave it empty to use the key this build came with."
                        else "This build has no key of its own, so nothing plays until you set one.",
                    label = "API key",
                    hint = "Paste the API key",
                    unsetSummary = if (BuildConfig.MYPIKPAK_KEY.isNotBlank()) "Built-in key" else "Not set · nothing loads",
                    setSummary = { "Key ending ${it.takeLast(4)}" },
                    get = { pref.getString(MYPIKPAK_KEY_PREF, "").orEmpty().trim() },
                    set = { pref.edit { putString(MYPIKPAK_KEY_PREF, it) } },
                    check = { key ->
                        try {
                            val code = app.get(
                                "${proxyOf(pref)}/browse/${MyPikPakLtxParser.SHARE_ID}?limit=1",
                                headers = mapOf("Authorization" to "Bearer $key"), timeout = 20L,
                            ).code
                            when (code) {
                                in 200..299 -> SettingCheck(true, "Key accepted")
                                401 -> SettingCheck(false, "The proxy rejected this key")
                                else -> SettingCheck(false, "The proxy answered HTTP $code")
                            }
                        } catch (e: Exception) {
                            SettingCheck(false, "Couldn't reach the proxy, check the URL and your connection")
                        }
                    },
                ),
                SettingField(
                    kind = SettingField.Kind.URL,
                    title = "Proxy URL",
                    description = "Address of your mypikpak-proxy Cloudflare Worker. Leave it empty to use $MYPIKPAK_DEFAULT_PROXY.",
                    label = "Proxy URL",
                    hint = MYPIKPAK_DEFAULT_PROXY,
                    unsetSummary = "Default · ${MYPIKPAK_DEFAULT_PROXY.removePrefix("https://")}",
                    setSummary = { "Custom · ${it.removePrefix("https://").removePrefix("http://").substringBefore('/')}" },
                    get = { pref.getString(MYPIKPAK_URL_PREF, "").orEmpty().trim() },
                    set = { pref.edit { putString(MYPIKPAK_URL_PREF, it) } },
                    normalize = ::normalizeSettingUrl,
                    clearLabel = "Reset",
                ),
            ),
        ),
    )
}
