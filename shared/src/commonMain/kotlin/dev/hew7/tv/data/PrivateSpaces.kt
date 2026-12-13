package dev.hew7.tv.data

import dev.hew7.tv.platform.PrefsFiles
import dev.hew7.tv.platform.Sealer
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Private spaces: providers that only show after their 6-digit code is typed in Search, plus the
 * private hide and lock choices for groups, channels and providers.
 *
 * Nothing here may show whether a space is in use:
 * - [SLOTS] slots always exist from the first start, each the same size. A slot in use holds its
 *   providers encrypted (AES-256-GCM) under a key made from its code (PBKDF2); a free slot holds
 *   random bytes. Both are then sealed again by [Sealer] (the device's key), so the two can't be told
 *   apart, and a list can only be read with its code.
 * - Each code opens its own space, so making a new one never reveals or touches another.
 * - Checking a code always tries every slot and takes the same time, right or wrong.
 * - Wrong codes are never reported; past [MAX_TRIES] in [TRY_WINDOW_MS] even a right one is ignored
 *   until the window ends, silently.
 *
 * The private choices ([State]) are sealed by the device's key only: the app must apply them while
 * every space is closed.
 */
class PrivateSpaces(files: PrefsFiles, private val sealer: Sealer) {

    private val prefs = files.open(PREFS)
    private val random = SecureRandom()

    init {
        if (!prefs.contains(KEY_SALT)) prefs.edit {
            putString(KEY_SALT, b64(ByteArray(16).also(random::nextBytes)))
            for (i in 0 until SLOTS) putString(slotKey(i), b64(filler(i)))
            putString(KEY_STATE, b64(sealState(State())))
        }.also {
            // Saved twice, so whatever a later save leaves beside the file (a PC keeps a .bak copy) is there from the start.
            prefs.edit { putString(KEY_STATE, b64(sealState(State()))) }
        }
    }

    /** An open space: its slot, the key its code made, and its providers. */
    class Space internal constructor(internal val slot: Int, internal val key: ByteArray, val providers: List<Profile>) {
        fun has(id: String) = providers.any { it.id == id }
    }

    // ---- Spaces ----

    /** The space [code] opens, or null (wrong code, a free slot, or too many tries just now). */
    @Synchronized fun open(code: String): Space? {
        if (!isValidCode(code)) return null
        val state = state()
        val now = System.currentTimeMillis()
        if (now - state.triesSince !in 0 until TRY_WINDOW_MS) { state.tries = 0; state.triesSince = now }
        if (state.tries >= MAX_TRIES) { saveState(state); return null }
        val found = find(derive(code))
        if (found == null) state.tries++ else state.tries = 0
        saveState(state)
        return found
    }

    /**
     * Opens the space for [code], making it first if no space has that code. Null when every slot is
     * in use.
     */
    @Synchronized fun create(code: String): Space? {
        require(isValidCode(code))
        val key = derive(code)
        find(key)?.let { return it }
        val state = state()
        val free = (0 until SLOTS).firstOrNull { !state.used[it] } ?: return null
        val space = Space(free, key, emptyList())
        writeSlot(space)
        state.used[free] = true
        saveState(state)
        return space
    }

    /** [space] with [providers], saved. */
    @Synchronized fun save(space: Space, providers: List<Profile>): Space {
        val updated = Space(space.slot, space.key, providers.distinctBy { it.id }.take(MAX_PROVIDERS))
        writeSlot(updated)
        return updated
    }

    /** [space] under [newCode]; null when another space already has that code. */
    @Synchronized fun changeCode(space: Space, newCode: String): Space? {
        require(isValidCode(newCode))
        val key = derive(newCode)
        val other = find(key)
        if (other != null && other.slot != space.slot) return null
        val updated = Space(space.slot, key, space.providers)
        writeSlot(updated)
        return updated
    }

    /** Frees [space]'s slot (its providers' own data is removed by the caller). */
    @Synchronized fun delete(space: Space) {
        prefs.edit { putString(slotKey(space.slot), b64(filler(space.slot))) }
        val state = state()
        state.used[space.slot] = false
        saveState(state)
    }

    /** Every slot opened with [key]; the one that opens, if any. Always tries them all. */
    private fun find(key: ByteArray): Space? {
        var found: Space? = null
        for (i in 0 until SLOTS) {
            val providers = readSlot(i, key)
            if (providers != null && found == null) found = Space(i, key, providers)
        }
        return found
    }

    private fun readSlot(i: Int, key: ByteArray): List<Profile>? = runCatching {
        val sealed = unb64(prefs.getString(slotKey(i), null) ?: return null)
        val inner = sealer.open(sealed, slotAad(i))
        val plain = gcmOpen(key, inner, slotAad(i)) ?: return null
        try {
            val len = ((plain[0].toInt() and 0xff) shl 8) or (plain[1].toInt() and 0xff)
            if (len > plain.size - 2) return null
            val list = Json.parseToJsonElement(plain.copyOfRange(2, 2 + len).decodeToString()).jsonObject["providers"]!!.jsonArray
            list.take(MAX_PROVIDERS).mapNotNull { e ->
                val o = e.jsonObject
                val id = text(o["id"])?.takeIf(Profiles::isValidId)?.takeIf { it != Profiles.FIRST } ?: return@mapNotNull null
                val kind = Profile.Kind.entries.firstOrNull { it.name == text(o["kind"]) } ?: Profile.Kind.LOGIN
                Profile(id, Profiles.cleanName(text(o["name"]).orEmpty()).ifEmpty { kind.label }, kind)
            }
        } finally { plain.fill(0) }
    }.getOrNull()

    private fun writeSlot(space: Space) {
        val list = JsonArray(space.providers.map { JsonObject(mapOf("id" to JsonPrimitive(it.id), "name" to JsonPrimitive(it.name), "kind" to JsonPrimitive(it.kind.name))) })
        val json = JsonObject(mapOf("providers" to list)).toString().encodeToByteArray()
        check(json.size <= SLOT_PLAIN - 2)
        val plain = ByteArray(SLOT_PLAIN)
        plain[0] = (json.size shr 8).toByte(); plain[1] = json.size.toByte()
        json.copyInto(plain, 2)
        try {
            val sealed = sealer.seal(gcmSeal(space.key, plain, slotAad(space.slot)), slotAad(space.slot))
            prefs.edit { putString(slotKey(space.slot), b64(sealed)) }
        } finally { plain.fill(0); json.fill(0) }
    }

    /** Random bytes the size of a slot in use, sealed the same way. */
    private fun filler(i: Int): ByteArray = sealer.seal(ByteArray(SLOT_PLAIN + NONCE + TAG).also(random::nextBytes), slotAad(i))

    private fun derive(code: String): ByteArray {
        val salt = prefs.getString(KEY_SALT, null)?.let(::unb64) ?: ByteArray(16)
        val spec = PBEKeySpec(code.toCharArray(), salt, ITERATIONS, 256)
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }

    private fun gcmSeal(key: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
        c.updateAAD(aad)
        return nonce + c.doFinal(plain)
    }

    private fun gcmOpen(key: ByteArray, sealed: ByteArray, aad: ByteArray): ByteArray? = runCatching {
        if (sealed.size != SLOT_PLAIN + NONCE + TAG) return null
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, sealed, 0, NONCE))
        c.updateAAD(aad)
        c.doFinal(sealed, NONCE, sealed.size - NONCE)
    }.getOrNull()

    // ---- Private choices ----

    /** Private hides and locks of one provider's groups (as AppSettings.groupKey) and channels. */
    class Choices(
        val hiddenGroups: MutableSet<String> = HashSet(),
        val lockedGroups: MutableSet<String> = HashSet(),
        val hiddenChannels: MutableSet<String> = HashSet(),
        val lockedChannels: MutableSet<String> = HashSet(),
    ) {
        val isEmpty get() = hiddenGroups.isEmpty() && lockedGroups.isEmpty() && hiddenChannels.isEmpty() && lockedChannels.isEmpty()
    }

    internal class State(
        val used: BooleanArray = BooleanArray(SLOTS),
        var tries: Int = 0,
        var triesSince: Long = 0,
        val lockedProviders: MutableSet<String> = HashSet(),
        val choices: MutableMap<String, Choices> = HashMap(),
    )

    @Volatile private var cachedState: State? = null

    /** A copy of [profile]'s private choices (empty when none). */
    @Synchronized fun choices(profile: String): Choices = state().choices[profile]?.let {
        Choices(HashSet(it.hiddenGroups), HashSet(it.lockedGroups), HashSet(it.hiddenChannels), HashSet(it.lockedChannels))
    } ?: Choices()

    /** Changes [profile]'s private choices through [change], and saves them. */
    @Synchronized fun editChoices(profile: String, change: (Choices) -> Unit) {
        val state = state()
        val c = state.choices.getOrPut(profile) { Choices() }
        change(c)
        listOf(c.hiddenGroups, c.lockedGroups, c.hiddenChannels, c.lockedChannels).forEach { set ->
            set.removeAll { !isItemKey(it) }
            while (set.size > MAX_CHOICES) set.remove(set.first())
        }
        if (c.isEmpty) state.choices.remove(profile)
        saveState(state)
    }

    @Synchronized fun lockedProviders(): Set<String> = state().lockedProviders.toSet()

    @Synchronized fun setProviderLocked(id: String, locked: Boolean) {
        require(Profiles.isValidId(id))
        val state = state()
        if (locked) state.lockedProviders += id else state.lockedProviders -= id
        saveState(state)
    }

    /** Forgets [profile]'s private choices and lock (when the provider is removed). */
    @Synchronized fun forget(profile: String) {
        val state = state()
        if (state.choices.remove(profile) != null || state.lockedProviders.remove(profile)) saveState(state)
    }

    private fun state(): State = cachedState ?: readState().also { cachedState = it }

    private fun readState(): State = runCatching {
        val sealed = unb64(prefs.getString(KEY_STATE, null)!!)
        val plain = sealer.open(sealed, STATE_AAD)
        val len = ((plain[0].toInt() and 0xff) shl 24) or ((plain[1].toInt() and 0xff) shl 16) or ((plain[2].toInt() and 0xff) shl 8) or (plain[3].toInt() and 0xff)
        require(len in 0..plain.size - 4)
        val o = Json.parseToJsonElement(plain.copyOfRange(4, 4 + len).decodeToString()).jsonObject
        plain.fill(0)
        val state = State()
        (o["used"] as? JsonArray)?.take(SLOTS)?.forEachIndexed { i, e -> state.used[i] = (e as? JsonPrimitive)?.booleanOrNull == true }
        state.tries = ((o["tries"] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(0, MAX_TRIES)
        state.triesSince = (o["since"] as? JsonPrimitive)?.longOrNull ?: 0
        state.lockedProviders += strings(o["lockedProviders"]).filter(Profiles::isValidId)
        (o["choices"] as? JsonObject)?.forEach { (id, e) ->
            val c = e as? JsonObject ?: return@forEach
            if (!Profiles.isValidId(id)) return@forEach
            state.choices[id] = Choices(
                strings(c["hg"]).filterTo(HashSet(), ::isItemKey),
                strings(c["lg"]).filterTo(HashSet(), ::isItemKey),
                strings(c["hc"]).filterTo(HashSet(), ::isItemKey),
                strings(c["lc"]).filterTo(HashSet(), ::isItemKey),
            )
        }
        state
        // Damaged data fails closed for the spaces (all slots look used, so none is overwritten) and
        // loses only the choices.
    }.getOrElse { State(used = BooleanArray(SLOTS) { true }, tries = MAX_TRIES, triesSince = System.currentTimeMillis()) }

    private fun saveState(state: State) {
        cachedState = state
        prefs.edit { putString(KEY_STATE, b64(sealState(state))) }
    }

    private fun sealState(state: State): ByteArray {
        val o = JsonObject(mapOf(
            "used" to JsonArray(state.used.map { JsonPrimitive(it) }),
            "tries" to JsonPrimitive(state.tries), "since" to JsonPrimitive(state.triesSince),
            "lockedProviders" to arr(state.lockedProviders),
            "choices" to JsonObject(state.choices.mapValues { (_, c) ->
                JsonObject(mapOf("hg" to arr(c.hiddenGroups), "lg" to arr(c.lockedGroups), "hc" to arr(c.hiddenChannels), "lc" to arr(c.lockedChannels)))
            }),
        ))
        val json = o.toString().encodeToByteArray()
        // Padded to whole blocks, so the size says little about how much is hidden.
        val plain = ByteArray(((json.size + 4) / STATE_BLOCK + 1) * STATE_BLOCK)
        plain[0] = (json.size shr 24).toByte(); plain[1] = (json.size shr 16).toByte(); plain[2] = (json.size shr 8).toByte(); plain[3] = json.size.toByte()
        json.copyInto(plain, 4)
        try { return sealer.seal(plain, STATE_AAD) } finally { plain.fill(0); json.fill(0) }
    }

    private fun arr(set: Set<String>) = JsonArray(set.map(::JsonPrimitive))
    private fun strings(e: JsonElement?): List<String> = (e as? JsonArray)?.take(MAX_CHOICES)?.mapNotNull { text(it) }.orEmpty()
    private fun text(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    companion object {
        const val SLOTS = 4
        const val MAX_PROVIDERS = 10
        /** Codes are exactly this many digits. */
        const val MIN_CODE = 6
        const val MAX_CODE = 6
        /** Typed in Search, this starts making a new private space. */
        const val NEW_SPACE_WORD = "#private"
        private const val SLOT_PLAIN = 2048
        private const val NONCE = 12
        private const val TAG = 16
        private const val STATE_BLOCK = 4096
        private const val MAX_CHOICES = 5000
        private const val ITERATIONS = 50_000
        const val MAX_TRIES = 12
        internal const val TRY_WINDOW_MS = 10 * 60_000L
        private const val PREFS = "vault"
        private const val KEY_SALT = "salt"
        private const val KEY_STATE = "state"
        private val STATE_AAD = "hew7tv/private/state/v1".encodeToByteArray()

        private fun slotKey(i: Int) = "s$i"
        private fun slotAad(i: Int) = "hew7tv/private/slot/v1/$i".encodeToByteArray()

        fun isValidCode(code: String) = code.length in MIN_CODE..MAX_CODE && code.all { it in '0'..'9' }

        /** A group key or channel id as stored: short, one line. */
        private fun isItemKey(s: String) = s.isNotEmpty() && s.length <= 256 && s.none { it.isISOControl() }

        private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
        private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
    }
}
