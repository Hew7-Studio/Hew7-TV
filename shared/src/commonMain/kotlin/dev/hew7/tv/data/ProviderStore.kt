package dev.hew7.tv.data

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.ProviderConfig
import dev.hew7.tv.core.security.Secret
import dev.hew7.tv.platform.JSONArray
import dev.hew7.tv.platform.JSONObject
import dev.hew7.tv.platform.PrefsFiles
import dev.hew7.tv.platform.Sealer
import java.util.Base64

/** A package's servers in the order to try them (the first is the main one) and the one in use. */
class PackageServers(val servers: List<ProviderUrl>, val active: Int) {
    companion object {
        const val MAX = 10
    }
}

/**
 * Keeps the provider login on this device, sealed by [Sealer] (on a TV: AES-256-GCM under a key in
 * the Android Keystore, which never leaves its secure hardware; on a PC: the system's per-user
 * protection). Only the sealed bytes are written to app storage, which is excluded from backups.
 */
class ProviderStore(files: PrefsFiles, private val sealer: Sealer, private val profile: String = Profiles.FIRST) {

    private val prefs = files.open(if (profile == Profiles.FIRST) PREFS else "${PREFS}_${profile}")

    // Binds each encrypted value to its purpose and its provider, so none can be swapped for another.
    private val aad = if (profile == Profiles.FIRST) AAD else "hew7tv/provider/v1/${profile}".encodeToByteArray()
    private val guideAad = if (profile == Profiles.FIRST) GUIDE_AAD else "hew7tv/guide/v1/${profile}".encodeToByteArray()

    /**
     * Saves [config]. For a package, [pkg] also keeps its other servers (the login is shared), and
     * [config]'s server is the one in use.
     */
    fun save(config: ProviderConfig, pkg: PackageServers? = null) {
        val json = JSONObject().apply {
            if (pkg != null) {
                put("servers", JSONArray().apply { pkg.servers.forEach { put(it.full()) } })
                put("active", pkg.active)
            }
            when (config) {
                is ProviderConfig.Xtream -> {
                    put("type", "xtream")
                    put("server", config.server.full())
                    put("username", config.username.reveal())
                    put("password", config.password.reveal())
                }
                is ProviderConfig.M3u -> {
                    put("type", "m3u")
                    put("playlist", config.playlist.reveal())
                }
                is ProviderConfig.Stalker -> {
                    put("type", "stalker")
                    put("portal", config.portal.full())
                    put("mac", config.mac.reveal())
                    config.serial?.let { put("serial", it.reveal()) }
                    config.deviceId?.let { put("device_id", it.reveal()) }
                    config.deviceId2?.let { put("device_id2", it.reveal()) }
                    config.signature?.let { put("signature", it.reveal()) }
                    config.model?.let { put("model", it) }
                }
                is ProviderConfig.LocalPlaylist -> {
                    put("type", "local")
                    put("file", config.fileId)
                    put("name", config.name)
                }
            }
            put("insecure", config.allowInsecure)
        }
        prefs.edit { putString(KEY_BLOB, encrypt(json.toString().encodeToByteArray(), aad)) }
    }

    /** The saved provider's details as stored (plain), for an encrypted backup; null when there are none. */
    fun exportPlain(): String? = prefs.getString(KEY_BLOB, null)?.let { runCatching { decrypt(it, aad).decodeToString() }.getOrNull() }

    /** Saves details from a backup; kept only if they read back as a provider, else nothing is kept. */
    fun importPlain(plain: String): Boolean {
        if (plain.length > 16_384) return false
        prefs.edit { putString(KEY_BLOB, encrypt(plain.encodeToByteArray(), aad)) }
        if (load() == null) { clear(); return false }
        return true
    }

    /** The saved provider, or null if there is none or it can no longer be decrypted. */
    fun load(): ProviderConfig? {
        val blob = prefs.getString(KEY_BLOB, null) ?: return null
        val plain = try {
            decrypt(blob, aad).decodeToString()
        } catch (e: Exception) {
            // The key was reset (e.g. after a system update) or the data is damaged: ask to sign in again.
            clear()
            return null
        }
        // Only a failed decryption removes the login; details that can't be read leave it in place.
        return try {
            val json = JSONObject(plain)
            val insecure = json.optBoolean("insecure", false)
            when (json.getString("type")) {
                "xtream" -> {
                    val server = (ProviderUrl.parse(json.getString("server")) as? UrlCheck.Valid)?.url ?: return null
                    ProviderConfig.Xtream(server, Secret(json.getString("username")), Secret(json.getString("password")), insecure)
                }
                "m3u" -> ProviderConfig.M3u(Secret(json.getString("playlist")), insecure)
                "local" -> json.getString("file").takeIf(ProviderConfig.LocalPlaylist::isFileId)
                    ?.let { ProviderConfig.LocalPlaylist(it, json.optString("name").take(80).ifEmpty { "Playlist file" }, insecure) }
                "stalker" -> {
                    val portal = (ProviderUrl.parse(json.getString("portal")) as? UrlCheck.Valid)?.url ?: return null
                    fun id(key: String) = dev.hew7.tv.core.provider.stalker.StalkerIdentity.clean(json.optString(key))?.let(::Secret)
                    ProviderConfig.Stalker(portal, Secret(json.getString("mac")), insecure, id("serial"), id("device_id"), id("device_id2"), id("signature"),
                        json.optString("model").takeIf { it in dev.hew7.tv.core.provider.stalker.StalkerClient.MODEL_NAMES })
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** A package's servers, main first, or null for a single login or playlist. */
    fun loadPackage(): PackageServers? {
        val blob = prefs.getString(KEY_BLOB, null) ?: return null
        return try {
            val json = JSONObject(decrypt(blob, aad).decodeToString())
            val list = json.optJSONArray("servers") ?: return null
            val servers = (0 until minOf(list.length(), PackageServers.MAX)).mapNotNull { (ProviderUrl.parse(list.getString(it)) as? UrlCheck.Valid)?.url }
            if (servers.isEmpty()) null else PackageServers(servers, json.optInt("active", 0).coerceIn(servers.indices))
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Where the TV guide comes from. Saved encrypted like the login, because guide addresses from a
     * playlist usually contain it.
     */
    fun saveGuideSources(urls: List<ProviderUrl>) {
        val json = JSONArray().apply { urls.forEach { put(it.full()) } }
        prefs.edit { putString(KEY_GUIDE, encrypt(json.toString().encodeToByteArray(), guideAad)) }
    }

    fun loadGuideSources(): List<ProviderUrl> {
        val blob = prefs.getString(KEY_GUIDE, null) ?: return emptyList()
        return try {
            val json = JSONArray(decrypt(blob, guideAad).decodeToString())
            (0 until json.length()).mapNotNull { (ProviderUrl.parse(json.getString(it)) as? UrlCheck.Valid)?.url }
        } catch (e: Exception) {
            prefs.edit { remove(KEY_GUIDE) }
            emptyList()
        }
    }

    fun clear() {
        prefs.edit {
            remove(KEY_BLOB)
            remove(KEY_GUIDE)
        }
    }

    private fun encrypt(plain: ByteArray, aad: ByteArray): String = Base64.getEncoder().encodeToString(sealer.seal(plain, aad))

    private fun decrypt(blob: String, aad: ByteArray): ByteArray = sealer.open(Base64.getDecoder().decode(blob), aad)

    private companion object {
        const val PREFS = "provider"
        const val KEY_BLOB = "config"
        const val KEY_GUIDE = "guide"
        // Binds the ciphertext to its purpose, so it can't be swapped for another encrypted value.
        val AAD = "hew7tv/provider/v1".encodeToByteArray()
        val GUIDE_AAD = "hew7tv/guide/v1".encodeToByteArray()
    }
}
