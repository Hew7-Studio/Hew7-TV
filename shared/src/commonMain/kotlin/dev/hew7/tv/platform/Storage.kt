package dev.hew7.tv.platform

/*
 * Settings and secrets, the same on every system. Android keeps settings in SharedPreferences and
 * seals secrets with a key in its Keystore; a PC keeps a settings file in the user's own app folder
 * and seals secrets with the operating system's per-user protection (DPAPI on Windows).
 */

/** A named set of settings, under the names Android's SharedPreferences uses. */
interface Prefs {
    fun getString(key: String, default: String?): String?
    fun getBoolean(key: String, default: Boolean): Boolean
    fun getInt(key: String, default: Int): Int
    fun getLong(key: String, default: Long): Long
    fun getStringSet(key: String, default: Set<String>?): Set<String>?
    fun contains(key: String): Boolean

    /** Changes several values at once; they're saved together. */
    fun edit(action: Editor.() -> Unit)

    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putStringSet(key: String, value: Set<String>?): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
    }
}

/**
 * Files in the app's own private storage (picked playlists' copies), by names the app makes itself.
 * Implementations accept only such names, so nothing here can reach outside that folder.
 */
interface LocalFiles {
    /** Copies [from] into the file [name], replacing it; false (and nothing kept) past [maxBytes]. */
    fun write(name: String, from: okio.Source, maxBytes: Long): Boolean
    fun read(name: String): okio.Source?
    fun delete(name: String)

    companion object {
        /** Names the app makes: letters, digits, dot, dash; no folders. */
        val NAME = Regex("[a-z0-9][a-z0-9.-]{0,63}")
    }
}

/** Opens and deletes named settings on this system. */
interface PrefsFiles {
    fun open(name: String): Prefs
    fun delete(name: String)
}

/**
 * Encrypts small secrets (logins) so only this app, for this user on this device, can read them.
 * [aad] binds each one to its purpose and provider, so encrypted values can't be swapped around.
 */
interface Sealer {
    fun seal(plain: ByteArray, aad: ByteArray): ByteArray
    /** Throws if [sealed] was changed, belongs to another purpose, or the key is gone. */
    fun open(sealed: ByteArray, aad: ByteArray): ByteArray
}
