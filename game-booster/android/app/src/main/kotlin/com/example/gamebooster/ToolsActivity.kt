package com.example.gamebooster

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** Dialog kecil untuk memilih aplikasi yang tidak boleh ditutup saat boost. */
class ToolsActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("booster", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        exclusions(builder)
        builder.setOnDismissListener { finish() }.show()
    }

    private fun exclusions(builder: AlertDialog.Builder) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        val keep = prefs.getStringSet("keep", Booster.DEFAULT_KEEP)!!.toMutableSet()
        builder.setTitle("Centang yang TIDAK boleh ditutup")
            .setMultiChoiceItems(
                apps.map { it.second as CharSequence }.toTypedArray(),
                apps.map { it.first in keep }.toBooleanArray(),
            ) { _, index, checked ->
                if (checked) keep.add(apps[index].first) else keep.remove(apps[index].first)
                prefs.edit().putStringSet("keep", keep.toSet()).apply()
            }
            .setPositiveButton("Selesai", null)
    }

    companion object {
        const val PAGE = "page"
        const val EXCLUDE = "exclude"
    }
}
