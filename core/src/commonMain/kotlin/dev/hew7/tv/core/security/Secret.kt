package dev.hew7.tv.core.security

/**
 * A password, token or key. Printing, logging or string-building it shows a fixed mask, so a secret
 * can't leak through a log line or an error report by accident; [reveal] is the one deliberate way out.
 */
class Secret(private val value: String) {

    /** The real value. Call it only where the secret is actually sent or stored encrypted. */
    fun reveal(): String = value

    val isEmpty: Boolean get() = value.isEmpty()

    override fun toString(): String = MASK

    /** Compares in time that doesn't depend on where the values first differ. */
    override fun equals(other: Any?): Boolean {
        if (other !is Secret) return false
        val a = value.encodeToByteArray()
        val b = other.value.encodeToByteArray()
        var diff = a.size xor b.size
        for (i in 0 until maxOf(a.size, b.size)) {
            diff = diff or ((a.getOrElse(i) { 0 }.toInt()) xor (b.getOrElse(i) { 0 }.toInt()))
        }
        return diff == 0
    }

    // Equal secrets must share a hash code, but a hash of the value would leak information about it.
    override fun hashCode(): Int = 0

    companion object {
        const val MASK = "••••••"
    }
}
