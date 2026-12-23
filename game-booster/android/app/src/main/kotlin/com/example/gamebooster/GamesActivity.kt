package com.example.gamebooster

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle

/** Dialog tambah/hapus game, dibuka dari notifikasi. */
class GamesActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val detector = GameDetector(this)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }
            .distinctBy { it.first }
            .sortedWith(compareBy({ !detector.isGame(it.first) }, { it.second.lowercase() }))

        val names = apps.map { it.second as CharSequence }.toTypedArray()
        val checked = apps.map { detector.isGame(it.first) }.toBooleanArray()

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Centang aplikasi yang dianggap game")
            .setMultiChoiceItems(names, checked) { _, index, isChecked ->
                detector.setGame(apps[index].first, isChecked)
            }
            .setPositiveButton("Selesai", null)
            .setOnDismissListener { finish() }
            .show()
    }
}
