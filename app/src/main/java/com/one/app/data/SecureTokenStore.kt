package com.one.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureTokenStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun load(): String {
        val ivText = preferences.getString(KEY_IV, null) ?: return ""
        val ciphertextText = preferences.getString(KEY_CIPHERTEXT, null)
            ?: throw IllegalStateException("Encrypted backend token is incomplete.")
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(GCM_TAG_LENGTH_BITS, Base64.decode(ivText, Base64.NO_WRAP)),
            )
            String(
                cipher.doFinal(Base64.decode(ciphertextText, Base64.NO_WRAP)),
                Charsets.UTF_8,
            )
        } catch (exception: GeneralSecurityException) {
            throw IllegalStateException("Could not decrypt the saved backend token.", exception)
        } catch (exception: IllegalArgumentException) {
            throw IllegalStateException("Saved backend token data is invalid.", exception)
        }
    }

    fun save(token: String) {
        if (token.isBlank()) return
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            preferences.edit()
                .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString(
                    KEY_CIPHERTEXT,
                    Base64.encodeToString(cipher.doFinal(token.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP),
                )
                .apply()
        } catch (exception: GeneralSecurityException) {
            throw IllegalStateException("Could not securely save the backend token.", exception)
        }
    }

    fun clear() {
        preferences.edit().remove(KEY_IV).remove(KEY_CIPHERTEXT).apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existingKey != null) return existingKey

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFERENCES_NAME = "one-secure-settings"
        const val KEY_IV = "backend_token_iv"
        const val KEY_CIPHERTEXT = "backend_token_ciphertext"
        const val KEY_ALIAS = "com.one.app.backend-token"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_LENGTH_BITS = 128
    }
}
