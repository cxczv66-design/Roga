package com.example.data.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.secureKeysDataStore by preferencesDataStore(name = "smart_code_studio_secure_keys")

private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
private const val KEY_ALIAS = "smart_code_studio_direct_keys_v1"
private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_LENGTH_BITS = 128

data class DirectKeysState(
    val geminiApiKey: String = "",
    val llmApiKey: String = "",
    val llmBaseUrl: String = DEFAULT_LLM_BASE_URL,
) {
    val hasGeminiKey: Boolean get() = geminiApiKey.isNotBlank()
    val hasLlmKey: Boolean get() = llmApiKey.isNotBlank()

    companion object {
        const val DEFAULT_LLM_BASE_URL = "https://api.deepseek.com/v1"
    }
}

/**
 * Encrypts user-supplied direct provider API keys (BYOK) using Android Keystore AES-256-GCM
 * and stores ciphertext in Preferences DataStore. Never ships or hardcodes keys.
 */
class SecureKeyStorage(context: Context) {
    private val appContext = context.applicationContext

    private object Keys {
        val GEMINI_KEY_ENC = stringPreferencesKey("enc_gemini_api_key")
        val LLM_KEY_ENC = stringPreferencesKey("enc_llm_api_key")
        val LLM_BASE_URL = stringPreferencesKey("direct_llm_base_url")
    }

    val directKeysFlow: Flow<DirectKeysState> = appContext.secureKeysDataStore.data.map { prefs ->
        DirectKeysState(
            geminiApiKey = decryptValue(prefs[Keys.GEMINI_KEY_ENC].orEmpty()),
            llmApiKey = decryptValue(prefs[Keys.LLM_KEY_ENC].orEmpty()),
            llmBaseUrl = prefs[Keys.LLM_BASE_URL]?.takeIf { it.isNotBlank() }
                ?: DirectKeysState.DEFAULT_LLM_BASE_URL,
        )
    }

    suspend fun saveDirectKeys(
        geminiApiKey: String,
        llmApiKey: String,
        llmBaseUrl: String,
    ) {
        val cleanGemini = geminiApiKey.trim()
        val cleanLlm = llmApiKey.trim()
        val cleanBase = llmBaseUrl.trim().trimEnd('/').ifBlank {
            DirectKeysState.DEFAULT_LLM_BASE_URL
        }
        appContext.secureKeysDataStore.edit { prefs ->
            if (cleanGemini.isBlank()) {
                prefs.remove(Keys.GEMINI_KEY_ENC)
            } else {
                prefs[Keys.GEMINI_KEY_ENC] = encryptValue(cleanGemini)
            }
            if (cleanLlm.isBlank()) {
                prefs.remove(Keys.LLM_KEY_ENC)
            } else {
                prefs[Keys.LLM_KEY_ENC] = encryptValue(cleanLlm)
            }
            prefs[Keys.LLM_BASE_URL] = cleanBase
        }
    }

    private fun getOrCreateAesKey(): SecretKey? = runCatching {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return@runCatching existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        generator.generateKey()
    }.getOrNull()

    private fun encryptValue(plainText: String): String {
        if (plainText.isBlank()) return ""
        val key = getOrCreateAesKey() ?: return ""
        return runCatching {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
            "v1:$ivB64:$ctB64"
        }.getOrDefault("")
    }

    private fun decryptValue(encoded: String): String {
        if (encoded.isBlank()) return ""
        if (!encoded.startsWith("v1:")) return ""
        val parts = encoded.split(":", limit = 3)
        if (parts.size != 3) return ""
        val key = getOrCreateAesKey() ?: return ""
        return runCatching {
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipherBytes = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrDefault("")
    }
}
