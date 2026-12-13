package dev.hew7.tv.desktop

import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinCrypt
import dev.hew7.tv.platform.Prefs
import dev.hew7.tv.platform.PrefsFiles
import dev.hew7.tv.platform.Sealer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * [PrefsFiles] on a PC: one small JSON file per set, in the user's own app folder (which Windows lets
 * only that user and administrators read). Secrets in them are sealed by [DpapiSealer] first.
 */
class DesktopPrefsFiles(private val folder: Path) : PrefsFiles {
    private val opened = HashMap<String, FilePrefs>()

    override fun open(name: String): Prefs = synchronized(opened) {
        opened.getOrPut(name) { FilePrefs(fileOf(name)) }
    }

    override fun delete(name: String) = synchronized(opened) {
        opened.remove(name)?.forget()
        Files.deleteIfExists(fileOf(name))
        Files.deleteIfExists(fileOf(name).resolveSibling("$name.json.bak"))
        Unit
    }

    private fun fileOf(name: String): Path {
        // Names come from the app's own code; checked anyway so one can never point outside the folder.
        require(NAME.matches(name)) { "bad settings name" }
        return folder.resolve("$name.json")
    }

    private companion object {
        val NAME = Regex("[A-Za-z0-9._-]{1,64}")
    }
}

private class FilePrefs(private val file: Path) : Prefs {
    // The copy kept from before the last save: a damaged file falls back to it rather than starting
    // afresh, which would also quietly drop the parental PIN. (Set before [values], which reads it.)
    private val backup = file.resolveSibling(file.fileName.toString() + ".bak")
    private val values: MutableMap<String, JsonElement> = load()
    private var gone = false

    private fun load(): MutableMap<String, JsonElement> = read(file) ?: read(backup) ?: HashMap()

    private fun read(from: Path): MutableMap<String, JsonElement>? = runCatching {
        if (!Files.exists(from)) return@runCatching null
        HashMap((Json.parseToJsonElement(Files.readString(from)) as JsonObject).toMap())
    }.getOrNull()

    fun forget() = synchronized(this) {
        values.clear()
        gone = true
    }

    private fun get(key: String): JsonElement? = synchronized(this) { values[key] }

    override fun getString(key: String, default: String?) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: default
    override fun getBoolean(key: String, default: Boolean) = (get(key) as? JsonPrimitive)?.booleanOrNull ?: default
    override fun getInt(key: String, default: Int) = (get(key) as? JsonPrimitive)?.longOrNull?.toInt() ?: default
    override fun getLong(key: String, default: Long) = (get(key) as? JsonPrimitive)?.longOrNull ?: default
    override fun getStringSet(key: String, default: Set<String>?): Set<String>? =
        (get(key) as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }?.toSet() ?: default
    override fun contains(key: String) = get(key) != null

    override fun edit(action: Prefs.Editor.() -> Unit) = synchronized(this) {
        val changes = LinkedHashMap<String, JsonElement?>()
        var clear = false
        object : Prefs.Editor {
            override fun putString(key: String, value: String?) = apply { changes[key] = value?.let(::JsonPrimitive) }
            override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = JsonPrimitive(value) }
            override fun putInt(key: String, value: Int) = apply { changes[key] = JsonPrimitive(value) }
            override fun putLong(key: String, value: Long) = apply { changes[key] = JsonPrimitive(value) }
            override fun putStringSet(key: String, value: Set<String>?) = apply { changes[key] = value?.let { s -> JsonArray(s.map(::JsonPrimitive)) } }
            override fun remove(key: String) = apply { changes[key] = null }
            override fun clear() = apply { clear = true }
        }.action()
        // As on Android: clear() goes first, whatever order it was called in.
        if (clear) values.clear()
        for ((k, v) in changes) if (v == null) values.remove(k) else values[k] = v
        if (!gone) save()
    }

    /** Written to a new file that then replaces the old one, so a crash mid-write never leaves half a file. */
    private fun save() {
        Files.createDirectories(file.parent)
        val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.writeString(tmp, JsonObject(values).toString())
        if (read(file) != null) Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING)
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}

/**
 * [Sealer] on Windows: DPAPI, Windows' own protection for a user's secrets (what browsers use for saved
 * passwords). Only this Windows user on this PC can open what it seals; copying the settings file to
 * another PC or account gets nothing. [aad] goes in as DPAPI's extra entropy, so each sealed value
 * only opens for its own purpose and provider.
 */
class DpapiSealer : Sealer {
    override fun seal(plain: ByteArray, aad: ByteArray): ByteArray {
        try {
            val blob = Crypt32Util.cryptProtectData(plain, aad, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, "Hew7 TV", null)
            return byteArrayOf(VERSION) + blob
        } finally {
            plain.fill(0)
        }
    }

    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
        require(sealed.size > 1 && sealed[0] == VERSION) { "unknown format" }
        return Crypt32Util.cryptUnprotectData(sealed.copyOfRange(1, sealed.size), aad, WinCrypt.CRYPTPROTECT_UI_FORBIDDEN, null)
    }

    private companion object {
        // Not Android's format (1), so a value from one system is never mistaken for the other's.
        const val VERSION: Byte = 2
    }
}
