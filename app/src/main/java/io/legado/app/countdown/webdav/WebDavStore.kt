package io.legado.app.countdown.webdav

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * One atomic preferences document for the optional WebDAV mirror.
 * Credentials are encrypted with an Android Keystore AES-GCM key.
 */
internal object WebDavStore {
    data class Config(
        val baseUrl: String,
        val userName: String,
        val password: String,
    )

    data class State(
        val config: Config? = null,
        val autoBackup: Boolean = true,
        val dirtyRevision: Long = 0,
        val savedRevision: Long = 0,
        val lastVerified: Long = 0,
        val lastRestored: Long = 0,
        val lastError: String? = null,
        val retryCount: Int = 0,
    ) {
        val enabled: Boolean get() = autoBackup && config != null
    }

    private val lock = Any()
    private const val PREFERENCES = "countaway_webdav"
    private const val STATE_KEY = "configuration_v1"
    private const val KEY_ALIAS = "countaway_webdav_credentials_v1"
    private const val STATE_VERSION = 3
    private const val IV_LENGTH = 12

    fun read(context: Context): State = synchronized(lock) { readUnsafe(context) }

    fun write(context: Context, state: State): State = synchronized(lock) {
        persist(context, state)
        state
    }

    fun update(context: Context, transform: (State) -> State): State = synchronized(lock) {
        val replacement = transform(readUnsafe(context))
        persist(context, replacement)
        replacement
    }

    fun isEnabled(context: Context): Boolean =
        runCatching { read(context).enabled }.getOrDefault(false)

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private fun persist(context: Context, state: State) {
        check(preferences(context).edit().putString(STATE_KEY, encode(state).toString()).commit()) {
            "WebDAV settings were not saved"
        }
    }

    private fun readUnsafe(context: Context): State {
        val saved = preferences(context).getString(STATE_KEY, null) ?: return State()
        val o = JSONObject(saved)
        val version = o.getInt("version")
        val config = when (version) {
            1 -> o.optJSONObject("config")?.let {
                Config(
                    baseUrl = it.getString("baseUrl"),
                    userName = it.optString("userName"),
                    password = it.optString("password"),
                )
            }
            2, STATE_VERSION -> o.optString("encryptedConfig").takeIf(String::isNotBlank)?.let {
                decryptConfig(it)
            }
            else -> error("Unsupported WebDAV metadata")
        }
        val state = State(
            config = config,
            autoBackup = o.optBoolean("autoBackup", true),
            dirtyRevision = o.optLong("dirtyRevision", 0),
            savedRevision = o.optLong("savedRevision", 0),
            lastVerified = o.optLong("lastVerified", 0),
            lastRestored = o.optLong("lastRestored", 0),
            lastError = o.optString("lastError").takeIf(String::isNotBlank),
            retryCount = o.optInt("retryCount", 0).coerceAtLeast(0),
        )
        // Migrate the previous plaintext preferences format immediately.
        if (version != STATE_VERSION) persist(context, state)
        return state
    }

    private fun encode(state: State) = JSONObject().apply {
        put("version", STATE_VERSION)
        put("encryptedConfig", state.config?.let(::encryptConfig) ?: "")
        put("autoBackup", state.autoBackup)
        put("dirtyRevision", state.dirtyRevision)
        put("savedRevision", state.savedRevision)
        put("lastVerified", state.lastVerified)
        put("lastRestored", state.lastRestored)
        put("lastError", state.lastError ?: "")
        put("retryCount", state.retryCount)
    }

    private fun encryptConfig(config: Config): String {
        val plain = JSONObject().apply {
            put("baseUrl", config.baseUrl)
            put("userName", config.userName)
            put("password", config.password)
        }.toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(plain)
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decryptConfig(encoded: String): Config {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > IV_LENGTH) { "Invalid encrypted WebDAV credentials" }
        val iv = combined.copyOfRange(0, IV_LENGTH)
        val ciphertext = combined.copyOfRange(IV_LENGTH, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
        val json = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
        return Config(
            baseUrl = json.getString("baseUrl"),
            userName = json.optString("userName"),
            password = json.optString("password"),
        )
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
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
}
