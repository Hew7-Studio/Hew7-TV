package dev.hew7.tv.data

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.platform.PrefsFiles
import dev.hew7.tv.platform.JSONArray
import dev.hew7.tv.platform.JSONObject
import java.security.SecureRandom

/** One saved provider: a login, a playlist link or a package. Its login lives encrypted in [ProviderStore]. */
data class Profile(val id: String, val name: String, val kind: Kind) {
    enum class Kind(private val labelEn: String) { LOGIN("Login"), PLAYLIST("Playlist Link"), PACKAGE("Package"), PORTAL("Portal");

    val label: String get() = tr(labelEn)
}
}

/**
 * The list of saved providers (up to [MAX]) and which one is in use. Only names and kinds are kept
 * here, never an address or a login, so this list needs no encryption.
 */
class Profiles(files: PrefsFiles) {

    private val prefs = files.open(PREFS)

    fun all(): List<Profile> = runCatching {
        val json = JSONArray(prefs.getString(KEY_LIST, null) ?: "[]")
        (0 until json.length()).mapNotNull { i ->
            val o = json.getJSONObject(i)
            val id = o.getString("id").takeIf(::isValidId) ?: return@mapNotNull null
            val kind = Profile.Kind.entries.firstOrNull { it.name == o.optString("kind") } ?: Profile.Kind.LOGIN
            Profile(id, cleanName(o.optString("name")).ifEmpty { kind.label }, kind)
        }.take(MAX)
    }.getOrDefault(emptyList())

    /** The provider in use; the first one when nothing was saved yet. */
    var selected: String
        get() = prefs.getString(KEY_SELECTED, null)?.takeIf(::isValidId) ?: FIRST
        set(value) { require(isValidId(value)); prefs.edit { putString(KEY_SELECTED, value) } }

    /** Adds [profile] or updates the one with its id. */
    fun put(profile: Profile) {
        val list = all().toMutableList()
        val at = list.indexOfFirst { it.id == profile.id }
        val clean = profile.copy(name = cleanName(profile.name).ifEmpty { profile.kind.label })
        if (at >= 0) list[at] = clean else if (list.size < MAX) list += clean else return
        write(list)
    }

    fun remove(id: String) = write(all().filter { it.id != id })

    fun isFull() = all().size >= MAX

    /** A new, unused id (random, so ids never repeat or reveal anything). */
    fun newId(): String {
        val taken = all().map { it.id }.toSet() + FIRST
        val random = SecureRandom()
        while (true) {
            val id = "p" + (0 until 10).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
            if (id !in taken) return id
        }
    }

    private fun write(list: List<Profile>) {
        val json = JSONArray()
        list.forEach { json.put(JSONObject().put("id", it.id).put("name", it.name).put("kind", it.kind.name)) }
        prefs.edit { putString(KEY_LIST, json.toString()) }
    }

    companion object {
        /** The id of the first provider, whose data keeps the names used before packages existed. */
        const val FIRST = "main"
        const val MAX = 10
        const val MAX_NAME = 40
        private const val PREFS = "profiles"
        private const val KEY_LIST = "list"
        private const val KEY_SELECTED = "selected"
        private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789"

        /** Ids end up in file names, so only these shapes are ever accepted. */
        fun isValidId(id: String) = id == FIRST || (id.length == 11 && id[0] == 'p' && id.drop(1).all { it in ALPHABET })

        /** A name as typed, without control characters or extra spaces, at most [MAX_NAME] long. */
        fun cleanName(text: String) = text.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(MAX_NAME)

        fun dbName(id: String) = if (id == FIRST) "catalog.db" else "catalog_${id}.db"
    }
}
