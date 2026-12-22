package com.wtx.aiagent.data

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** API key dienkripsi AES-GCM dengan kunci di AndroidKeyStore. */
class Vault(private val prefs: SharedPreferences) {
    private val alias = "wtx_agent_vault"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    /** Melempar exception jika Keystore gagal, supaya kunci tidak pernah disimpan polos. */
    fun put(id: String, secret: String) {
        if (secret.isEmpty()) {
            prefs.edit().remove(id).apply()
            return
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val blob = c.iv + c.doFinal(secret.toByteArray())
        prefs.edit().putString(id, Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }

    fun get(id: String): String {
        val stored = prefs.getString(id, null) ?: return ""
        return runCatching {
            val blob = Base64.decode(stored, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, blob, 0, 12))
            String(c.doFinal(blob, 12, blob.size - 12))
        }.getOrDefault("")
    }

    fun has(id: String) = prefs.contains(id)
}
