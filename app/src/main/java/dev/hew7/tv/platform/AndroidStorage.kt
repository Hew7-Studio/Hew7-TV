package dev.hew7.tv.platform

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** [PrefsFiles] on Android: private SharedPreferences (excluded from backups by the manifest). */
class AndroidPrefsFiles(context: Context) : PrefsFiles {
    private val app = context.applicationContext

    override fun open(name: String): Prefs = AndroidPrefs(app.getSharedPreferences(name, Context.MODE_PRIVATE))

    override fun delete(name: String) {
        app.deleteSharedPreferences(name)
    }
}

private class AndroidPrefs(private val p: SharedPreferences) : Prefs {
    override fun getString(key: String, default: String?) = p.getString(key, default)
    override fun getBoolean(key: String, default: Boolean) = p.getBoolean(key, default)
    override fun getInt(key: String, default: Int) = p.getInt(key, default)
    override fun getLong(key: String, default: Long) = p.getLong(key, default)
    override fun getStringSet(key: String, default: Set<String>?): Set<String>? = p.getStringSet(key, default)
    override fun contains(key: String) = p.contains(key)

    override fun edit(action: Prefs.Editor.() -> Unit) {
        val e = p.edit()
        object : Prefs.Editor {
            override fun putString(key: String, value: String?) = apply { e.putString(key, value) }
            override fun putBoolean(key: String, value: Boolean) = apply { e.putBoolean(key, value) }
            override fun putInt(key: String, value: Int) = apply { e.putInt(key, value) }
            override fun putLong(key: String, value: Long) = apply { e.putLong(key, value) }
            override fun putStringSet(key: String, value: Set<String>?) = apply { e.putStringSet(key, value) }
            override fun remove(key: String) = apply { e.remove(key) }
            override fun clear() = apply { e.clear() }
        }.action()
        e.apply()
    }
}

/**
 * [Sealer] on Android: AES-256-GCM under a key that lives in the Android Keystore (in the TV's secure
 * hardware where it has it), so the key itself can't be read by any app, this one included. The format
 * (version, IV length, IV, ciphertext) is what earlier versions wrote, so saved logins still open.
 */
class AndroidKeystoreSealer : Sealer {

    override fun seal(plain: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(aad)
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain)
        plain.fill(0)
        val out = ByteArray(2 + iv.size + sealed.size)
        out[0] = VERSION
        out[1] = iv.size.toByte()
        iv.copyInto(out, 2)
        sealed.copyInto(out, 2 + iv.size)
        return out
    }

    override fun open(sealed: ByteArray, aad: ByteArray): ByteArray {
        require(sealed.size > 2 && sealed[0] == VERSION) { "unknown format" }
        val ivLen = sealed[1].toInt()
        require(ivLen in 12..16 && sealed.size > 2 + ivLen) { "bad iv" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 2, ivLen))
        cipher.updateAAD(aad)
        return cipher.doFinal(sealed, 2 + ivLen, sealed.size - 2 - ivLen)
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // The Keystore picks a fresh random IV for every encryption.
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "hew7tv.provider.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val VERSION: Byte = 1
    }
}
