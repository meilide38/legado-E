package io.legado.app.countdown.webdav

import android.content.Context
import io.legado.app.help.AppWebDav
import org.json.JSONObject

/**
 * Stores CountAway sync metadata only. Server URL and credentials always come from
 * the reader app's existing AppWebDav configuration; they are never duplicated here.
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
        val lastSyncAt: Long = 0,
        val lastRestored: Long = 0,
        val lastError: String? = null,
        val retryCount: Int = 0,
        val lastUploadedAt: Long = 0,
    ) {
        val enabled: Boolean get() = autoBackup && config != null
    }

    private val lock = Any()
    private const val PREFERENCES = "countaway_webdav"
    private const val STATE_KEY = "configuration_v1"
    private const val STATE_VERSION = 6

    fun read(context: Context): State = synchronized(lock) {
        readUnsafe(context).copy(config = sharedConfig())
    }

    fun write(context: Context, state: State): State = synchronized(lock) {
        val current = state.copy(config = sharedConfig())
        persist(context, current)
        current
    }

    fun update(context: Context, transform: (State) -> State): State = synchronized(lock) {
        val current = readUnsafe(context).copy(config = sharedConfig())
        val replacement = transform(current).copy(config = sharedConfig())
        persist(context, replacement)
        replacement
    }

    fun isEnabled(context: Context): Boolean =
        runCatching { read(context).enabled }.getOrDefault(false)

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private fun sharedConfig(): Config? {
        val authorization = AppWebDav.authorization ?: return null
        return Config(
            baseUrl = AppWebDav.countdownBackupBaseUrl,
            userName = authorization.username,
            password = authorization.password,
        )
    }

    private fun persist(context: Context, state: State) {
        check(preferences(context).edit().putString(STATE_KEY, encode(state).toString()).commit()) {
            "WebDAV sync metadata was not saved"
        }
    }

    private fun readUnsafe(context: Context): State {
        val saved = preferences(context).getString(STATE_KEY, null)
            ?: return State(config = sharedConfig())
        val o = JSONObject(saved)
        val version = o.optInt("version", 1)
        require(version in 1..STATE_VERSION) { "Unsupported WebDAV metadata" }
        val state = State(
            config = sharedConfig(),
            // Preserve the existing background-backup preference, but discard the
            // old duplicate credentials when migrating versions 1–3.
            autoBackup = o.optBoolean("autoBackup", true),
            dirtyRevision = o.optLong("dirtyRevision", 0),
            savedRevision = o.optLong("savedRevision", 0),
            lastVerified = o.optLong("lastVerified", 0),
            lastUploadedAt = o.optLong("lastUploadedAt", o.optLong("lastVerified", 0)),
            lastSyncAt = o.optLong("lastSyncAt", o.optLong("lastVerified", 0)),
            lastRestored = o.optLong("lastRestored", 0),
            lastError = o.optString("lastError").takeIf(String::isNotBlank),
            retryCount = o.optInt("retryCount", 0).coerceAtLeast(0),
        )
        if (version != STATE_VERSION) persist(context, state)
        return state
    }

    private fun encode(state: State) = JSONObject().apply {
        put("version", STATE_VERSION)
        put("autoBackup", state.autoBackup)
        put("dirtyRevision", state.dirtyRevision)
        put("savedRevision", state.savedRevision)
        put("lastVerified", state.lastVerified)
        put("lastUploadedAt", state.lastUploadedAt)
        put("lastSyncAt", state.lastSyncAt)
        put("lastRestored", state.lastRestored)
        put("lastError", state.lastError ?: "")
        put("retryCount", state.retryCount)
    }
}
