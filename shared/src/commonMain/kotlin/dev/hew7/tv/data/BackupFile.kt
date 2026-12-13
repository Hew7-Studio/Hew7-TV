package dev.hew7.tv.data

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A backup file's sealing: the contents are encrypted with AES-256-GCM under a key made from the
 * viewer's password (PBKDF2-HMAC-SHA256, random salt, many rounds), so the file can't be read or
 * changed without the password; any change, or a wrong password, makes it fail to open.
 *
 * Layout: "HEW7TVBK", version (1 byte), rounds (4), salt (16), nonce (12), then the sealed contents.
 * The header is authenticated too, so the rounds and salt can't be tampered with either.
 */
object BackupFile {
    private val MAGIC = "HEW7TVBK".encodeToByteArray()
    private const val VERSION: Byte = 1
    private const val ROUNDS = 600_000
    /** Rounds accepted when opening (a file can't make the TV spin for minutes). */
    private val ROUND_RANGE = 100_000..2_000_000
    private const val SALT = 16
    private const val NONCE = 12
    /** A real backup is a few kilobytes; anything far bigger isn't one. */
    const val MAX_BYTES = 4 * 1024 * 1024
    const val MIN_PASSWORD = 8

    fun seal(plain: ByteArray, password: CharArray): ByteArray {
        require(password.size >= MIN_PASSWORD) { "password too short" }
        val random = SecureRandom()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val header = ByteBuffer.allocate(MAGIC.size + 1 + 4 + SALT).put(MAGIC).put(VERSION).putInt(ROUNDS).put(salt).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ROUNDS), GCMParameterSpec(128, nonce))
        cipher.updateAAD(header)
        return header + nonce + cipher.doFinal(plain)
    }

    /** The contents, or null when it isn't a backup, the password is wrong, or the file was changed. */
    fun open(file: ByteArray, password: CharArray): ByteArray? = runCatching {
        if (file.size > MAX_BYTES || file.size < MAGIC.size + 1 + 4 + SALT + NONCE + 16) return null
        val b = ByteBuffer.wrap(file)
        val magic = ByteArray(MAGIC.size).also { b.get(it) }
        if (!magic.contentEquals(MAGIC) || b.get() != VERSION) return null
        val rounds = b.int.takeIf { it in ROUND_RANGE } ?: return null
        val salt = ByteArray(SALT).also { b.get(it) }
        val nonce = ByteArray(NONCE).also { b.get(it) }
        val sealed = ByteArray(b.remaining()).also { b.get(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt, rounds), GCMParameterSpec(128, nonce))
        cipher.updateAAD(file, 0, MAGIC.size + 1 + 4 + SALT)
        cipher.doFinal(sealed)
    }.getOrNull()

    private fun key(password: CharArray, salt: ByteArray, rounds: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, rounds, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
