package dev.voxt.android.llm

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface ApiKeyStore {
    fun get(apiKeyId: String): String?
    fun put(apiKeyId: String, apiKey: String)
    fun remove(apiKeyId: String)
}

class InMemoryApiKeyStore : ApiKeyStore {
    private val keys = ConcurrentHashMap<String, String>()
    override fun get(apiKeyId: String): String? = keys[apiKeyId]
    override fun put(apiKeyId: String, apiKey: String) {
        require(apiKeyId.isNotBlank())
        if (apiKey.isBlank()) remove(apiKeyId) else keys[apiKeyId] = apiKey
    }
    override fun remove(apiKeyId: String) { keys.remove(apiKeyId) }
    override fun toString(): String = "InMemoryApiKeyStore(redacted)"
}

class AndroidKeystoreApiKeyStore(context: Context) : ApiKeyStore {
    private val preferences = context.applicationContext.getSharedPreferences("voxt_llm_secrets", Context.MODE_PRIVATE)

    override fun get(apiKeyId: String): String? = synchronized(lock) {
        val ciphertext = preferences.getString("$apiKeyId.ciphertext", null) ?: return@synchronized null
        val initializationVector = preferences.getString("$apiKeyId.iv", null)
            ?: throw IllegalStateException("Encrypted credential is incomplete")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(initializationVector, Base64.NO_WRAP)))
        cipher.updateAAD(apiKeyId.toByteArray(Charsets.UTF_8))
        String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    override fun put(apiKeyId: String, apiKey: String): Unit = synchronized(lock) {
        require(apiKeyId.isNotBlank())
        if (apiKey.isBlank()) {
            remove(apiKeyId)
            return@synchronized
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        cipher.updateAAD(apiKeyId.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(apiKey.toByteArray(Charsets.UTF_8))
        check(preferences.edit()
            .putString("$apiKeyId.ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
            .putString("$apiKeyId.iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .commit()) { "Could not save encrypted credential" }
    }

    override fun remove(apiKeyId: String): Unit = synchronized(lock) {
        check(preferences.edit().remove("$apiKeyId.ciphertext").remove("$apiKeyId.iv").commit()) {
            "Could not remove encrypted credential"
        }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build())
        }.generateKey()
    }

    override fun toString(): String = "AndroidKeystoreApiKeyStore(redacted)"

    companion object {
        private const val KEY_ALIAS = "dev.voxt.android.llm.api_keys.v1"
        private val lock = Any()
    }
}
