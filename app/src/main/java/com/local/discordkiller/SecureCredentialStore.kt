package com.local.discordkiller

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object SecureCredentialStore {
    private const val PREFS_NAME = "discord_killer_secure"
    private const val KEY_IV = "cred_iv"
    private const val KEY_DATA = "cred_data"
    private const val KEYSTORE_ALIAS = "discord_killer_pin_aes_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(KEYSTORE_ALIAS, null)
        if (existing is SecretKey) return existing

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }

    private fun deleteKeyAlias() {
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(KEYSTORE_ALIAS)) {
                ks.deleteEntry(KEYSTORE_ALIAS)
            }
        } catch (_: Exception) {
        }
    }

    private fun encryptOnce(context: Context, secret: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
        prefs(context).edit()
            .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .putString(KEY_DATA, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    fun saveCredential(context: Context, secret: String): Boolean {
        if (secret.isEmpty()) return false
        return try {
            encryptOnce(context, secret)
            true
        } catch (_: Exception) {
            // Recreate alias once on Keystore error
            try {
                deleteKeyAlias()
                encryptOnce(context, secret)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun loadCredential(context: Context): String? {
        val p = prefs(context)
        val ivB64 = p.getString(KEY_IV, null) ?: return null
        val dataB64 = p.getString(KEY_DATA, null) ?: return null
        return try {
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val data = Base64.decode(dataB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    // Fast check without decrypting on every onResume
    fun hasCredential(context: Context): Boolean {
        val p = prefs(context)
        return !p.getString(KEY_IV, null).isNullOrEmpty() &&
            !p.getString(KEY_DATA, null).isNullOrEmpty()
    }

    fun clearCredential(context: Context) {
        prefs(context).edit()
            .remove(KEY_IV)
            .remove(KEY_DATA)
            .apply()
    }
}
