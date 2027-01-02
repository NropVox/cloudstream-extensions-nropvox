package com.nropvox

import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import com.lagradost.cloudstream3.MainActivity

/**
 * The catalog picker behind the plugin's settings button. It is not part of [JavStreamPlugin] because Cloudstream
 * Desktop without an Android SDK has no dialog classes, and then any class that names them fails to load.
 */
object JavStreamCatalogDialog {
    fun show(context: Context, prefs: SharedPreferences) {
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
