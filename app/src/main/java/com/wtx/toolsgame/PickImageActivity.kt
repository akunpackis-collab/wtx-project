package com.wtx.toolsgame

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.Toast
import com.wtx.toolsgame.overlay.CrosshairSettings
import java.io.File

/** Memilih gambar crosshair sendiri; disimpan (maks. 256 px) ke penyimpanan internal aplikasi. */
class PickImageActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            val ok = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val sample = (maxOf(bounds.outWidth, bounds.outHeight) / 512).coerceAtLeast(1)
                val bmp = contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: error("decode")
                val scale = 256f / maxOf(bmp.width, bmp.height)
                val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
                File(filesDir, "crosshair.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                CrosshairSettings(this).style = 4
            }.isSuccess
            Toast.makeText(this, if (ok) "Crosshair gambar dipasang" else "Gambar tidak dapat dibaca", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
