package dev.hew7.tv.data

import dev.hew7.tv.platform.Prefs
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The result of checking a PIN. */
sealed interface PinCheck {
    data object Ok : PinCheck
    data class Wrong(val triesLeft: Int) : PinCheck
    data class LockedOut(val secondsLeft: Long) : PinCheck
}

/**
 * One 4-digit PIN (the parental PIN, the lock PIN), kept in [prefs] under names starting with
 * [prefix]. The PIN itself is never stored: only a salted, deliberately slow hash (PBKDF2), so it
 * can't be read back from storage. Wrong tries lock entry for longer and longer.
 */
class PinStore(private val prefs: Prefs, private val prefix: String) {

    private val keyHash = prefix + "hash"
    private val keySalt = prefix + "salt"
    private val keyIter = prefix + "iterations"
    private val keyFailures = prefix + "failures"
    private val keyLockedUntil = prefix + "locked_until"
    private val keyLastFailure = prefix + "last_failure"

    val isSet: Boolean get() = prefs.contains(keyHash)

    fun set(pin: String) {
        require(isValidPin(pin))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit {
            putString(keySalt, b64(salt))
            putString(keyHash, b64(hash(pin, salt, ITERATIONS)))
            putInt(keyIter, ITERATIONS)
            putInt(keyFailures, 0)
            remove(keyLockedUntil)
        }
        lockedUntilNanos = 0
    }

    fun clear() {
        prefs.edit {
            remove(keyHash)
            remove(keySalt)
            remove(keyIter)
            remove(keyFailures)
            remove(keyLockedUntil)
        }
        lockedUntilNanos = 0
    }

    /**
     * Checks [pin]. After [FREE_TRIES] wrong tries each further one locks entry for longer:
     * 30 s, 1 min, 2 min … up to 15 min. The lockout survives restarts, and setting the clock
     * back doesn't shorten it. With no PIN set, anything is Ok.
     */
    fun check(pin: String): PinCheck {
        val now = System.currentTimeMillis()
        lockoutLeft(now)?.let { return PinCheck.LockedOut(it) }
        if (!isSet) return PinCheck.Ok
        // Damaged PIN data must never let anyone in: it fails closed.
        val salt = prefs.getString(keySalt, null)?.let(::unb64)
        val stored = prefs.getString(keyHash, null)?.let(::unb64)
        val iterations = prefs.getInt(keyIter, LEGACY_ITERATIONS)
        if (salt != null && stored != null && isValidPin(pin) && MessageDigest.isEqual(stored, hash(pin, salt, iterations))) {
            prefs.edit { putInt(keyFailures, 0); remove(keyLockedUntil); remove(keyLastFailure) }
            lockedUntilNanos = 0
            return PinCheck.Ok
        }
        val failures = prefs.getInt(keyFailures, 0) + 1
        prefs.edit {
            putInt(keyFailures, failures)
            putLong(keyLastFailure, now)
            if (failures >= FREE_TRIES) {
                val seconds = (30L shl (failures - FREE_TRIES).coerceAtMost(5)).coerceAtMost(MAX_LOCKOUT_S)
                putLong(keyLockedUntil, now + seconds * 1000)
                lockedUntilNanos = System.nanoTime() + seconds * 1_000_000_000
            }
        }
        return lockoutLeft(now)?.let { PinCheck.LockedOut(it) } ?: PinCheck.Wrong(FREE_TRIES - failures)
    }

    /**
     * True when [pin] is this PIN, without counting a wrong try; always false during a lockout.
     * Only for choosing which of two PINs to [check], so tries are still counted on one of them.
     */
    fun matches(pin: String): Boolean {
        if (lockoutLeft() != null || !isSet || !isValidPin(pin)) return false
        val salt = prefs.getString(keySalt, null)?.let(::unb64) ?: return false
        val stored = prefs.getString(keyHash, null)?.let(::unb64) ?: return false
        return MessageDigest.isEqual(stored, hash(pin, salt, prefs.getInt(keyIter, LEGACY_ITERATIONS)))
    }

    /** Seconds until PIN entry is allowed again, or null if it is allowed now. */
    fun lockoutLeft(now: Long = System.currentTimeMillis()): Long? {
        // While the app stays open, a clock set forward can't end the lockout early either: this
        // timer doesn't follow the clock. (After a restart only the saved time is left.)
        val running = if (lockedUntilNanos == 0L) 0 else (lockedUntilNanos - System.nanoTime() + 999_999_999) / 1_000_000_000
        val until = prefs.getLong(keyLockedUntil, 0)
        if (until == 0L) return running.takeIf { it > 0 }
        val last = prefs.getLong(keyLastFailure, 0)
        // A clock set back to before the last wrong try counts as still locked.
        if (now < last) return MAX_LOCKOUT_S
        return maxOf((until - now + 999) / 1000, running).takeIf { it > 0 }
    }

    /** When the current lockout ends on a timer that ignores clock changes; 0 when none is running. */
    @Volatile private var lockedUntilNanos = 0L

    companion object {
        const val PIN_LENGTH = 4

        // A 4-digit PIN has only 10,000 values, so no hash makes it strong; the lockout and the app
        // sandbox do that. The hash keeps the PIN unreadable, at a cost a budget TV checks in under a second.
        private const val ITERATIONS = 25_000
        private const val LEGACY_ITERATIONS = 120_000 // PINs saved before the count was stored
        private const val FREE_TRIES = 5
        private const val MAX_LOCKOUT_S = 15 * 60L

        fun isValidPin(pin: String) = pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }

        internal fun hash(pin: String, salt: ByteArray, iterations: Int): ByteArray {
            val spec = PBEKeySpec(pin.toCharArray(), salt, iterations.coerceIn(10_000, 1_000_000), 256)
            try {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }

        private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
        private fun unb64(text: String): ByteArray? = runCatching { Base64.getDecoder().decode(text) }.getOrNull()
    }
}
