package dev.hew7.tv.data

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.core.security.cleanText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import dev.hew7.tv.platform.PrefsFiles
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.ui.Backdrop
import dev.hew7.tv.ui.BackdropInterval
import dev.hew7.tv.ui.ThemeChoice
import java.security.SecureRandom

/**
 * The viewer's choices: theme, hidden and locked groups, recently watched channels and the
 * parental PIN. Nothing here is secret except the PIN, which is never stored: only a salted,
 * deliberately slow hash of it (PBKDF2), so the PIN can't be read back from the TV's storage.
 * Like everything else, this app storage is excluded from backups.
 */
class AppSettings(files: PrefsFiles) {

    private val prefs = files.open(PREFS)

    /** Automatic (sunrise and sunset) unless the viewer picked another (an earlier Dark choice is kept). */
    var themeChoice: ThemeChoice
        get() = ThemeChoice.entries.firstOrNull { it.name == prefs.getString(KEY_THEME, null) }
            ?: if (prefs.getBoolean(KEY_DARK, false)) ThemeChoice.DARK else ThemeChoice.AUTO
        set(value) = prefs.edit { putString(KEY_THEME, value.name); remove(KEY_DARK) }

    /**
     * The saved provider whose choices (groups, favourites, history, picture shapes) are read and
     * written. The first provider keeps the original key names, so nothing needs moving.
     */
    @Volatile var profile: String = Profiles.FIRST

    private fun p(key: String) = if (profile == Profiles.FIRST) key else "${profile}/${key}"

    // ---- Groups ----

    fun hidden(): Set<String> = prefs.getStringSet(p(KEY_HIDDEN), emptySet()).orEmpty().toSet()
    fun locked(): Set<String> = prefs.getStringSet(p(KEY_LOCKED), emptySet()).orEmpty().toSet()

    fun setHidden(kind: ContentKind, groupId: String, hide: Boolean) = toggle(p(KEY_HIDDEN), groupKey(kind, groupId), hide)
    fun setLocked(kind: ContentKind, groupId: String, lock: Boolean) = toggle(p(KEY_LOCKED), groupKey(kind, groupId), lock)

    private fun toggle(key: String, value: String, on: Boolean) {
        val set = prefs.getStringSet(key, emptySet()).orEmpty().toMutableSet()
        if (on) { if (set.size < MAX_GROUP_CHOICES) set += value } else set -= value
        prefs.edit { putStringSet(key, set) }
    }

    /** Choices tied to the current provider's groups and channels; the PIN and theme stay. */
    /**
     * True the first time a provider message with [id] and [text] comes (it's then remembered, so it
     * never shows again, after a restart or a new sign-in either). Only a short fingerprint is kept.
     */
    fun firstTimeMessage(id: String, text: String): Boolean {
        fun print(s: String) = java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(it) }
        val keys = listOf(print("id:$id"), print("text:$text"))
        val seen = prefs.getString(p(KEY_MESSAGES), null)?.split(',').orEmpty()
        if (keys.any { it in seen }) return false
        prefs.edit { putString(p(KEY_MESSAGES), (keys + seen).take(MAX_MESSAGES * 2).joinToString(",")) }
        return true
    }

    fun clearProviderChoices() = prefs.edit {
        remove(p(KEY_SPEED))
        remove(p(KEY_VERSIONS))
        remove(p(KEY_MESSAGES))
        remove(p(KEY_HIDDEN))
        remove(p(KEY_LOCKED))
        remove(p(KEY_RECENT))
        remove(p(KEY_FAVOURITES))
        remove(p(KEY_WATCH_LATER))
        remove(p(KEY_INTROS))
        remove(p(KEY_WATCHED))
        remove(p(KEY_LISTS))
        remove(p(KEY_HIDDEN_CHANNELS))
        remove(p(KEY_SHAPES))
    }

    // ---- Watch Later: films and series saved for later ("m:<id>", "s:<id>"), the newest first ----

    fun watchLater(): List<String> = prefs.getString(p(KEY_WATCH_LATER), null)?.split('\n')
        // Anything stored is checked again as it's read, as if it came from outside.
        ?.filter(::isLaterKey)?.distinct()?.take(MAX_WATCH_LATER).orEmpty()

    fun setWatchLater(key: String, on: Boolean) {
        if (!isLaterKey(key)) return
        val list = watchLater().filter { it != key }
        val updated = if (on) (listOf(key) + list).take(MAX_WATCH_LATER) else list
        prefs.edit { putString(p(KEY_WATCH_LATER), updated.joinToString("\n")) }
    }

    private fun isLaterKey(key: String) = key.length in 3..MAX_LATER_KEY && (key.startsWith("m:") || key.startsWith("s:")) && key.none { it.isISOControl() }

    // ---- Films and episodes watched to the end (or marked so), by resume key "m:<film>" / "e:<series>:<episode>" ----

    fun watched(): Set<String> = prefs.getString(p(KEY_WATCHED), null)?.split('\n')?.filter(::isWatchedKey)?.toSet().orEmpty()

    fun setWatched(keys: Collection<String>, on: Boolean) {
        val wanted = keys.filter(::isWatchedKey)
        if (wanted.isEmpty()) return
        val now = watched().toMutableList().apply { removeAll(wanted.toSet()) }
        // The newest first, so the oldest go when the list is full.
        val updated = if (on) (wanted + now).take(MAX_WATCHED) else now
        prefs.edit { putString(p(KEY_WATCHED), updated.joinToString("\n")) }
    }

    private fun isWatchedKey(key: String) = key.length in 3..MAX_LATER_KEY && (key.startsWith("e:") || key.startsWith("m:")) && key.none { it.isISOControl() }

    // ---- Favourite channels ----

    /** Favourite channel ids, in the order they were added. */
    fun favouriteChannels(): List<String> = prefs.getString(p(KEY_FAVOURITES), null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    fun setFavourite(id: String, on: Boolean) {
        if ('\n' in id) return
        val list = favouriteChannels().filter { it != id }
        val updated = if (on) (list + id).take(MAX_FAVOURITES) else list
        prefs.edit { putString(p(KEY_FAVOURITES), updated.joinToString("\n")) }
    }

    /** Moves favourite [id] [delta] places (−1 up, +1 down); false when it can't go further. */
    fun moveFavourite(id: String, delta: Int): Boolean {
        val list = favouriteChannels().toMutableList()
        if (!move(list, id, delta)) return false
        prefs.edit { putString(p(KEY_FAVOURITES), list.joinToString("\n")) }
        return true
    }

    // ---- The viewer's own channel lists ("Sports", "Kids"…) ----

    /** The viewer's lists, in the order they were made. */
    fun channelLists(): List<ChannelList> = prefs.getString(p(KEY_LISTS), null)
        ?.let { text -> runCatching { decodeLists(text) }.getOrNull() }
        // Anything stored is checked again as it's read, as if it came from outside.
        ?.mapNotNull { l -> cleanListName(l.name)?.let { name -> l.copy(name = name, channels = l.channels.filter(::isChannelId).distinct().take(MAX_LIST_CHANNELS)) } }
        ?.filter { isListId(it.id) }
        ?.take(MAX_LISTS)
        .orEmpty()

    private fun saveLists(lists: List<ChannelList>) = prefs.edit { putString(p(KEY_LISTS), encodeLists(lists)) }

    private fun encodeLists(lists: List<ChannelList>): String = JsonArray(lists.map { l ->
        JsonObject(mapOf("id" to JsonPrimitive(l.id), "name" to JsonPrimitive(l.name), "channels" to JsonArray(l.channels.map(::JsonPrimitive))))
    }).toString()

    private fun decodeLists(text: String): List<ChannelList> = json.parseToJsonElement(text).jsonArray.take(MAX_LISTS).mapNotNull { e ->
        val o = e.jsonObject
        val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
        val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
        val channels = o["channels"]?.jsonArray?.take(MAX_LIST_CHANNELS)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        ChannelList(id, name, channels)
    }

    /** Makes a list called [name] (holding [first], if given); null when the name is empty or there are already [MAX_LISTS]. */
    fun createList(name: String, first: String? = null): ChannelList? {
        val clean = cleanListName(name) ?: return null
        val lists = channelLists()
        if (lists.size >= MAX_LISTS) return null
        val id = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val list = ChannelList(id, clean, listOfNotNull(first?.takeIf(::isChannelId)))
        saveLists(lists + list)
        return list
    }

    fun renameList(id: String, name: String) {
        val clean = cleanListName(name) ?: return
        saveLists(channelLists().map { if (it.id == id) it.copy(name = clean) else it })
    }

    fun deleteList(id: String) = saveLists(channelLists().filter { it.id != id })

    /** Puts channel [channel] in list [id], or takes it out. */
    fun setInList(id: String, channel: String, on: Boolean) {
        if (!isChannelId(channel)) return
        saveLists(channelLists().map { l ->
            if (l.id != id) l
            else if (on) l.copy(channels = (l.channels.filter { it != channel } + channel).take(MAX_LIST_CHANNELS))
            else l.copy(channels = l.channels.filter { it != channel })
        })
    }

    /** Moves [channel] [delta] places within list [id]; false when it can't go further. */
    fun moveInList(id: String, channel: String, delta: Int): Boolean {
        var moved = false
        saveLists(channelLists().map { l ->
            if (l.id != id) l else l.channels.toMutableList().let { c -> moved = move(c, channel, delta); l.copy(channels = c) }
        })
        return moved
    }

    // ---- Backup ----

    /** This provider's choices (lists, favourites, hidden and locked groups…), for an encrypted backup. */
    fun exportProviderChoices(): dev.hew7.tv.platform.JSONObject = dev.hew7.tv.platform.JSONObject().apply {
        for (k in PROVIDER_STRINGS) prefs.getString(p(k), null)?.let { put(k, it) }
        for (k in PROVIDER_SETS) prefs.getStringSet(p(k), null)?.let { set -> put(k, dev.hew7.tv.platform.JSONArray().apply { set.forEach(::put) }) }
    }

    /** Puts back what [exportProviderChoices] made; each value is capped, and checked again as it's read. */
    fun importProviderChoices(o: dev.hew7.tv.platform.JSONObject) = prefs.edit {
        for (k in PROVIDER_STRINGS) o.optString(k).takeIf { it.isNotEmpty() }?.let { putString(p(k), it.take(MAX_BACKUP_TEXT)) }
        for (k in PROVIDER_SETS) o.optJSONArray(k)?.let { a ->
            putStringSet(p(k), (0 until minOf(a.length(), MAX_GROUP_CHOICES)).map { a.getString(it).take(MAX_ID * 2) }.toSet())
        }
    }

    /** App-wide choices (theme, background, font, subtitles, languages, start screen), for a backup. */
    fun exportAppChoices(): dev.hew7.tv.platform.JSONObject = dev.hew7.tv.platform.JSONObject().apply {
        for (k in APP_STRINGS) prefs.getString(k, null)?.let { put(k, it) }
        for (k in APP_BOOLEANS) if (prefs.contains(k)) put(k, prefs.getBoolean(k, true))
    }

    fun importAppChoices(o: dev.hew7.tv.platform.JSONObject) = prefs.edit {
        for (k in APP_STRINGS) o.optString(k).takeIf { it.isNotEmpty() }?.let { putString(k, it.take(200)) }
        for (k in APP_BOOLEANS) putBoolean(k, o.optBoolean(k, true))
    }

    // ---- Channels hidden one by one ----

    fun hiddenChannels(): Set<String> = prefs.getStringSet(p(KEY_HIDDEN_CHANNELS), emptySet()).orEmpty().filter(::isChannelId).toSet()

    fun setChannelHidden(id: String, hide: Boolean) {
        if (!isChannelId(id)) return
        toggle(p(KEY_HIDDEN_CHANNELS), id, hide)
    }

    private fun move(list: MutableList<String>, id: String, delta: Int): Boolean {
        val from = list.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in list.indices) return false
        list.add(to, list.removeAt(from))
        return true
    }

    // ---- Recently watched channels ----

    fun recentChannels(): List<String> = prefs.getString(p(KEY_RECENT), null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    fun addRecentChannel(id: String) {
        if ('\n' in id) return
        val list = (listOf(id) + recentChannels().filter { it != id }).take(MAX_RECENT)
        prefs.edit { putString(p(KEY_RECENT), list.joinToString("\n")) }
    }

    // ---- Player ----

    /** Audio language last picked in the player menu ("en", "fr"…); new videos start in it when they have it. */
    /** The font chosen here, used whenever Hew7 isn't there to follow (null: the default). */
    var fontChoice: String?
        get() = prefs.getString(KEY_FONT, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_FONT) else putString(KEY_FONT, value.take(16)) }

    var audioLanguage: String?
        get() = prefs.getString(KEY_AUDIO_LANG, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_AUDIO_LANG) else putString(KEY_AUDIO_LANG, value.take(12)) }

    /** Subtitle language last picked, or null for subtitles off. */
    var subtitleLanguage: String?
        get() = prefs.getString(KEY_SUB_LANG, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_SUB_LANG) else putString(KEY_SUB_LANG, value.take(12)) }

    /** How subtitles look apart from size (SubtitleLook.encode); null for the default look. */
    var subtitleLook: String?
        get() = prefs.getString(KEY_SUB_LOOK, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_SUB_LOOK) else putString(KEY_SUB_LOOK, value.take(200)) }

    /** The language for the app's screens: a code from I18n.languages, or "" to follow the device. */
    var language: String
        get() = prefs.getString(KEY_LANGUAGE, null)?.takeIf { c -> dev.hew7.tv.i18n.I18n.languages.any { it.code == c } } ?: ""
        set(value) = prefs.edit {
            if (dev.hew7.tv.i18n.I18n.languages.any { it.code == value }) putString(KEY_LANGUAGE, value) else remove(KEY_LANGUAGE)
        }

    var subtitleSize: String
        get() = prefs.getString(KEY_SUB_SIZE, null) ?: "MEDIUM"
        set(value) = prefs.edit { putString(KEY_SUB_SIZE, value) }

    /** How Dolby and DTS sound leaves the TV (an [dev.hew7.tv.player.AudioOutput] name). */
    var audioOutput: String
        get() = prefs.getString(KEY_AUDIO_OUT, null) ?: "AUTO"
        set(value) = prefs.edit { putString(KEY_AUDIO_OUT, value) }

    /** How often this provider's lists are fetched again by themselves (each provider has its own). */
    var autoRefresh: AutoRefresh
        get() = AutoRefresh.entries.firstOrNull { it.name == prefs.getString(p(KEY_AUTO_REFRESH), null) } ?: AutoRefresh.DAILY
        set(value) = prefs.edit { putString(p(KEY_AUTO_REFRESH), value.name) }

    /** The background behind the screens: a design's name, "PLAIN", or Automatic (the designs in turn). */
    var backgroundChoice: String
        get() = prefs.getString(KEY_BACKGROUND, null) ?: Backdrop.AUTO
        set(value) = prefs.edit { putString(KEY_BACKGROUND, value) }

    /** How often Automatic changes the background. */
    var backgroundInterval: BackdropInterval
        get() = BackdropInterval.entries.firstOrNull { it.name == prefs.getString(KEY_BACKGROUND_EVERY, null) } ?: BackdropInterval.DAY
        set(value) = prefs.edit { putString(KEY_BACKGROUND_EVERY, value.name) }

    /** Where Hew7 TV opens: Home, Live TV, or straight into the channel watched last. */
    var startScreen: StartScreen
        get() = StartScreen.entries.firstOrNull { it.name == prefs.getString(KEY_START, null) } ?: StartScreen.HOME
        set(value) = prefs.edit { putString(KEY_START, value.name) }

    /** Hew7 TV's own animations (opening, sliding, lift); Android's "Remove animations" also turns them off. */
    var animations: Boolean
        get() = prefs.getBoolean(KEY_ANIMATIONS, true)
        set(value) = prefs.edit { putBoolean(KEY_ANIMATIONS, value) }

    /** How fast video last arrived from this provider (Mb/s), for Smart Auto; null until measured. */
    var lastSpeedMbps: Double?
        get() = prefs.getString(p(KEY_SPEED), null)?.toDoubleOrNull()?.takeIf { it > 0 && it < 10_000 }
        set(value) = prefs.edit { if (value == null) remove(p(KEY_SPEED)) else putString(p(KEY_SPEED), "%.2f".format(java.util.Locale.ROOT, value)) }

    /** How each kind of version ("1080|en") went with this provider, -3 to 3 (see VersionPicker). */
    fun versionScores(): Map<String, Int> = prefs.getString(p(KEY_VERSIONS), null)?.lineSequence()
        ?.mapNotNull { line -> line.split('=').takeIf { it.size == 2 }?.let { (k, v) -> v.toIntOrNull()?.let { k to it.coerceIn(-3, 3) } } }
        ?.toMap().orEmpty()

    /** [kind] went well ([delta] up) or badly (down) with this provider. */
    fun adjustVersion(kind: String, delta: Int) {
        if ('\n' in kind || '=' in kind || kind.length > 40) return
        val scores = versionScores().toMutableMap()
        scores[kind] = ((scores[kind] ?: 0) + delta).coerceIn(-3, 3)
        prefs.edit { putString(p(KEY_VERSIONS), scores.entries.take(MAX_VERSION_KINDS).joinToString("\n") { "${it.key}=${it.value}" }) }
    }

    /** A series' episodes listed newest first instead of Episode 1 first (they still play in order). */
    var newestEpisodesFirst: Boolean
        get() = prefs.getBoolean(KEY_NEWEST_EPISODES, false)
        set(value) = prefs.edit { putBoolean(KEY_NEWEST_EPISODES, value) }

    // ---- The Adult section ----

    /** Seconds the app may be left untouched before the Adult section locks by itself. */
    var adultLockSeconds: Int
        get() = prefs.getInt(KEY_ADULT_LOCK, 120).coerceIn(MIN_ADULT_LOCK, MAX_ADULT_LOCK)
        set(value) = prefs.edit { putInt(KEY_ADULT_LOCK, value.coerceIn(MIN_ADULT_LOCK, MAX_ADULT_LOCK)) }

    private val adultPinStore = PinStore(prefs, "adultpin_")

    /** The Adult section's own PIN, apart from the parental one: 0000 until it's changed. */
    val adultPin: PinStore
        get() = adultPinStore.also { if (!it.isSet) it.set(DEFAULT_ADULT_PIN) }

    /** True when [text] (typed in Search) is the Adult section's opening code: *#, its four-letter word, *#. */
    fun isAdultCode(text: String): Boolean {
        val word = adultWordIn(text) ?: return false
        val salt = prefs.getString(KEY_ADULT_SALT, null)?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }
        val stored = prefs.getString(KEY_ADULT_WORD, null)?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }
        if (salt == null || stored == null) return word == DEFAULT_ADULT_WORD
        return java.security.MessageDigest.isEqual(stored, wordHash(word, salt))
    }

    /** Sets the opening code's word (four letters); false when [word] isn't one. Only a salted hash is kept. */
    fun setAdultWord(word: String): Boolean {
        val w = word.trim().lowercase()
        if (!isAdultWord(w)) return false
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val b64 = java.util.Base64.getEncoder()
        prefs.edit {
            putString(KEY_ADULT_SALT, b64.encodeToString(salt))
            putString(KEY_ADULT_WORD, b64.encodeToString(wordHash(w, salt)))
        }
        return true
    }

    /** Picture shape chosen for one title or channel ([key] like "m:123" or "c:456"), or null for the default. */
    fun pictureShape(key: String): String? =
        prefs.getString(p(KEY_SHAPES), null)?.lineSequence()?.firstOrNull { it.startsWith("${key}\t") }?.substringAfter('\t')

    fun setPictureShape(key: String, shape: String?) {
        if ('\n' in key || '\t' in key) return
        val others = prefs.getString(p(KEY_SHAPES), null)?.lines()?.filter { it.isNotEmpty() && !it.startsWith("${key}\t") }.orEmpty()
        val updated = (if (shape == null) others else listOf("${key}\t${shape}") + others).take(MAX_SHAPES)
        prefs.edit { putString(p(KEY_SHAPES), updated.joinToString("\n")) }
    }

    /** Where series [seriesId]'s intro ends (seconds), as learnt from skipping it; null when not known. */
    fun introEnd(seriesId: String): Int? =
        prefs.getString(p(KEY_INTROS), null)?.lineSequence()?.firstOrNull { it.startsWith("${seriesId}\t") }
            ?.substringAfter('\t')?.toIntOrNull()?.takeIf { it in INTRO_SECONDS }

    fun setIntroEnd(seriesId: String, seconds: Int) {
        if (seriesId.isEmpty() || seriesId.length > MAX_LATER_KEY || seriesId.any { it.isISOControl() } || seconds !in INTRO_SECONDS) return
        val others = prefs.getString(p(KEY_INTROS), null)?.lines()?.filter { it.isNotEmpty() && !it.startsWith("${seriesId}\t") }.orEmpty()
        prefs.edit { putString(p(KEY_INTROS), (listOf("${seriesId}\t${seconds}") + others).take(MAX_INTROS).joinToString("\n")) }
    }

    // ---- PINs ----

    /** The parental PIN (for groups locked in Parental Lock). */
    val parentalPin = PinStore(prefs, "pin_")

    /** The lock PIN, separate from the parental one, for providers, groups and channels locked privately. */
    val lockPin = PinStore(prefs, "lockpin_")

    val hasPin: Boolean get() = parentalPin.isSet
    fun setPin(pin: String) = parentalPin.set(pin)
    fun clearPin() = parentalPin.clear()
    fun checkPin(pin: String): PinCheck = parentalPin.check(pin)
    fun lockoutLeft(now: Long = System.currentTimeMillis()): Long? = parentalPin.lockoutLeft(now)

    companion object {
        private const val PREFS = "settings"
        private const val KEY_DARK = "dark_theme" // before Stage 6; read once, then replaced
        private const val KEY_THEME = "theme"
        private const val KEY_FONT = "font"
        private const val KEY_HIDDEN = "hidden_groups"
        private const val KEY_LOCKED = "locked_groups"
        private const val KEY_RECENT = "recent_channels"
        private const val KEY_FAVOURITES = "favourite_channels"
        private const val KEY_WATCH_LATER = "watch_later"
        private const val KEY_INTROS = "intro_ends"
        private const val KEY_WATCHED = "watched_episodes"
        private const val MAX_WATCHED = 3000
        private const val MAX_INTROS = 400
        private val INTRO_SECONDS = 15..300
        private const val MAX_WATCH_LATER = 300
        private const val MAX_LATER_KEY = 200
        private const val MAX_FAVOURITES = 500
        private const val KEY_AUDIO_LANG = "audio_language"
        private const val KEY_SUB_LANG = "subtitle_language"
        private const val KEY_SUB_SIZE = "subtitle_size"
        private const val KEY_AUDIO_OUT = "audio_output"
        private const val KEY_ANIMATIONS = "animations"
        private const val KEY_NEWEST_EPISODES = "newest_episodes_first"
        private const val KEY_SPEED = "last_speed_mbps"
        private const val KEY_VERSIONS = "version_scores"
        private const val MAX_VERSION_KINDS = 40
        private const val KEY_MESSAGES = "seen_messages"
        private const val MAX_MESSAGES = 50
        private const val KEY_ADULT_LOCK = "adult_lock_seconds"
        private const val KEY_ADULT_WORD = "adult_word_hash"
        private const val KEY_ADULT_SALT = "adult_word_salt"
        const val MIN_ADULT_LOCK = 15
        const val MAX_ADULT_LOCK = 30 * 60
        const val DEFAULT_ADULT_PIN = "0000"
        const val DEFAULT_ADULT_WORD = "late"
        /** The auto-lock times offered, in seconds. */
        val ADULT_LOCK_CHOICES = listOf(15, 30, 60, 120, 300, 600, 1800)

        fun isAdultWord(w: String) = w.length == 4 && w.all { it in 'a'..'z' }

        /** The word inside an opening code like *#late*# (any case), or null when [text] isn't one. */
        fun adultWordIn(text: String): String? {
            val t = text.trim()
            if (t.length != 8 || !t.startsWith("*#") || !t.endsWith("*#")) return null
            return t.substring(2, 6).lowercase().takeIf(::isAdultWord)
        }

        private fun wordHash(word: String, salt: ByteArray): ByteArray =
            java.security.MessageDigest.getInstance("SHA-256").run { update(salt); digest(word.toByteArray(Charsets.UTF_8)) }
        private const val KEY_START = "start_screen"
        private const val KEY_SUB_LOOK = "subtitle_look"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_BACKGROUND = "background"
        private const val KEY_BACKGROUND_EVERY = "background_every"
        private const val KEY_SHAPES = "picture_shapes"
        private const val MAX_SHAPES = 300
        private const val KEY_AUTO_REFRESH = "auto_refresh"
        private const val MAX_RECENT = 20
        private const val MAX_GROUP_CHOICES = 5000
        private const val KEY_LISTS = "channel_lists"
        private const val MAX_BACKUP_TEXT = 200_000
        /** What a backup carries, by name: never the PIN, its hash or its lockout. */
        private val PROVIDER_STRINGS get() = listOf(KEY_FAVOURITES, KEY_WATCH_LATER, KEY_WATCHED, KEY_LISTS, KEY_AUTO_REFRESH, KEY_SHAPES)
        private val PROVIDER_SETS get() = listOf(KEY_HIDDEN, KEY_LOCKED, KEY_HIDDEN_CHANNELS)
        private val APP_STRINGS get() = listOf(KEY_THEME, KEY_FONT, KEY_BACKGROUND, KEY_BACKGROUND_EVERY, KEY_SUB_SIZE, KEY_SUB_LOOK,
            KEY_AUDIO_LANG, KEY_SUB_LANG, KEY_START, KEY_AUDIO_OUT, KEY_LANGUAGE)
        private val APP_BOOLEANS get() = listOf(KEY_ANIMATIONS)
        private const val KEY_HIDDEN_CHANNELS = "hidden_channels"
        const val MAX_LISTS = 20
        private const val MAX_LIST_CHANNELS = 500
        const val MAX_LIST_NAME = 30
        private const val MAX_ID = 128
        private val json = Json

        /** A list's name: printable, single line, at most [MAX_LIST_NAME] characters; null when nothing's left. */
        fun cleanListName(raw: String?): String? = cleanText(raw, MAX_LIST_NAME)?.takeIf { it.isNotBlank() }

        private fun isChannelId(id: String) = id.isNotEmpty() && id.length <= MAX_ID && id.none { it == '\n' || it.isISOControl() }
        private fun isListId(id: String) = id.length in 1..32 && id.all { it.isLetterOrDigit() }
        const val PIN_LENGTH = PinStore.PIN_LENGTH

        fun isValidPin(pin: String) = PinStore.isValidPin(pin)

        fun groupKey(kind: ContentKind, groupId: String) = "${kind.ordinal}:${groupId}"
    }
}

/**
 * Automatic refresh of the channel, movie and series lists. It runs quietly while the home screen
 * is showing (or as Hew7 TV opens), never during playback, and keeps the old lists if it fails.
 * The TV guide refreshes on its own every 12 hours either way.
 */
enum class AutoRefresh(private val labelEn: String, val hours: Int?) {
    OFF("Off", null),
    ON_OPEN("Each time Hew7 TV opens", 0),
    HOURS_6("Every 6 hours", 6),
    HOURS_12("Every 12 hours", 12),
    DAILY("Every day", 24),
    DAYS_3("Every 3 days", 72),
    WEEKLY("Every week", 168);
    val label: String get() = tr(labelEn)


    /** True when lists loaded at [loadedAt] are due again; [opening] is true as the app comes to the front. */
    fun due(loadedAt: Long, now: Long, opening: Boolean): Boolean = when (val h = hours) {
        null -> false
        0 -> opening && now - loadedAt > MIN_GAP_MS
        else -> now - loadedAt >= h * 3_600_000L
    }

    companion object {
        /** "Each time it opens" still skips a refresh made in the last few minutes. */
        const val MIN_GAP_MS = 10 * 60_000L
    }
}

/** One of the viewer's own channel lists: a name and channel ids, in the viewer's order. */
data class ChannelList(val id: String, val name: String, val channels: List<String>)

/** Where Hew7 TV opens. */
enum class StartScreen(private val labelEn: String, private val detailEn: String) {
    HOME("Home", "Films, series and what's on"),
    LIVE("Live TV", "The channel list"),
    LAST_CHANNEL("Last Channel", "Straight into the channel you watched last"),;

    val label: String get() = tr(labelEn)
    val detail: String get() = tr(detailEn)
}
