package dev.hew7.tv.data

import dev.hew7.tv.core.provider.inOrder

import dev.hew7.tv.core.provider.AdultCheck

import dev.hew7.tv.i18n.tr
import okhttp3.Request
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.net.YouTubeTarget
import dev.hew7.tv.core.net.YouTubeLink
import dev.hew7.tv.core.provider.CategoryNode
import dev.hew7.tv.core.provider.CategoryTree
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.RequestPolicy
import dev.hew7.tv.core.provider.LoadProgress
import dev.hew7.tv.core.provider.LoadStep
import dev.hew7.tv.core.provider.LoadSummary
import dev.hew7.tv.core.provider.ProviderConfig
import dev.hew7.tv.core.provider.ProviderLoader
import dev.hew7.tv.core.provider.StreamAddress
import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.platform.AppInfo
import dev.hew7.tv.platform.Platform
import dev.hew7.tv.core.guide.GuideLoader
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.Details
import dev.hew7.tv.core.provider.SeriesDetails
import dev.hew7.tv.platform.SqlFiles
import dev.hew7.tv.platform.PrefsFiles
import dev.hew7.tv.platform.Sealer
import dev.hew7.tv.platform.LocalFiles
import dev.hew7.tv.core.provider.CatchUp
import dev.hew7.tv.ui.PickedFile
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/** Signs in to a provider, loads its catalog, remembers it, and answers what the screens need. */
class ProviderRepository private constructor(platform: Platform) {

    private val sqlFiles: SqlFiles = platform.sql
    private val prefsFiles: PrefsFiles = platform.prefs
    private val sealer: Sealer = platform.sealer
    private val files: LocalFiles = platform.files

    /** Every saved provider; each has its own encrypted login, catalog, guide, history and choices. */
    val profiles = Profiles(prefsFiles)

    /** Private spaces, and the private hide and lock choices (see [PrivateSpaces]). */
    val privateSpaces = PrivateSpaces(prefsFiles, sealer)

    @Volatile private var profileId = startProfile()

    /** The saved provider to open on: the one last used, unless it's privately locked and another isn't. */
    private fun startProfile(): String {
        val saved = profiles.selected.takeIf { id -> id == Profiles.FIRST || profiles.all().any { it.id == id } } ?: Profiles.FIRST
        if (!AppSettings(prefsFiles).lockPin.isSet) return saved
        val locked = privateSpaces.lockedProviders()
        return saved.takeIf { it !in locked } ?: profiles.all().firstOrNull { it.id !in locked }?.id ?: saved
    }
    @Volatile private var store = ProviderStore(prefsFiles, sealer, profileId)
    @Volatile private var db = CatalogDb(sqlFiles, Profiles.dbName(profileId))

    /** The provider in use. */
    fun currentProfile(): String = profileId

    // The screens' reads and small writes, one at a time.
    private val dbThread = Executors.newSingleThreadExecutor { r -> Thread(r, "hew7tv-db") }.asCoroutineDispatcher()
    // Loading a provider's lists, and the guide, each on a thread of its own (a load's database
    // transaction must stay on one thread): they take up to minutes, and meanwhile the screens keep
    // reading the current lists on dbThread (the database runs in WAL mode). Below normal priority,
    // so the screen stays smooth while they run.
    private val loadThread = Executors.newSingleThreadExecutor { r -> Thread(r, "hew7tv-load").apply { priority = BACKGROUND_PRIORITY } }.asCoroutineDispatcher()
    private val guideThread = Executors.newSingleThreadExecutor { r -> Thread(r, "hew7tv-guide").apply { priority = BACKGROUND_PRIORITY } }.asCoroutineDispatcher()

    /** When this repository (in effect the app) started, for [afterStartUp]. */
    private val startedAt = System.currentTimeMillis()

    /**
     * Waits until the app has been open [START_QUIET_MS]: refreshes started as it opens wait, so the
     * home screen loads first, on a TV that may itself be busy just after switching on.
     */
    suspend fun afterStartUp() {
        val wait = startedAt + START_QUIET_MS - System.currentTimeMillis()
        if (wait > 0) delay(wait)
    }

    @Volatile private var cached: ProviderConfig? = null

    /** Development only (ignored in release builds): a guide to use instead of the playlist's own. */
    @Volatile var debugGuide: ProviderUrl? = null

    fun savedConfig(): ProviderConfig? = cached ?: store.load().also { cached = it }

    /**
     * When each saved provider's subscription runs out (seconds since 1970), as its last load said;
     * providers that don't say are left out. Others' saved lists are only read, never changed.
     */
    suspend fun expiries(): Map<String, Long> = withContext(dbThread) {
        profiles.all().mapNotNull { p ->
            val at = if (p.id == profileId) db.summary()?.expiresAt
                else runCatching { CatalogDb(sqlFiles, Profiles.dbName(p.id)).let { other -> try { other.summary()?.expiresAt } finally { other.close() } } }.getOrNull()
            at?.let { p.id to it }
        }.toMap()
    }

    suspend fun savedSummary(): SavedSummary? = withContext(dbThread) { db.summary() }.also { streamLimit = it?.maxConnections }

    /**
     * How many streams the provider's plan allows at once (null: it doesn't say). Multi-view shows no
     * more channels than this, and recording warns when it's one.
     */
    @Volatile var streamLimit: Int? = null
        private set

    // ---- Hidden and locked groups ----

    val settings = AppSettings(prefsFiles).also { it.profile = profileId }

    init {
        // A provider saved before there could be several becomes the first one in the list.
        if (profiles.all().isEmpty()) {
            val first = ProviderStore(prefsFiles, sealer, Profiles.FIRST).load()
            if (first != null) {
                val kind = when (first) {
                    is ProviderConfig.M3u -> Profile.Kind.PLAYLIST
                    is ProviderConfig.Stalker -> Profile.Kind.PORTAL
                    else -> Profile.Kind.LOGIN
                }
                profiles.put(Profile(Profiles.FIRST, hostOf(first).orEmpty(), kind))
            }
        }
    }

    // ---- Saved providers ----

    /** Makes [id] the provider in use. Its own lists, guide and history come with it. */
    suspend fun switchTo(id: String) = withContext(dbThread) {
        require(Profiles.isValidId(id))
        if (id == profileId) return@withContext
        guideJob?.cancelAndJoin()
        db.close()
        profileId = id
        store = ProviderStore(prefsFiles, sealer, id)
        db = CatalogDb(sqlFiles, Profiles.dbName(id))
        cached = null
        portalClient = null
        settings.profile = id
        if (addingPrivate) knownPrivate += id
        privateInUse = id in knownPrivate
        if (!privateInUse) { profiles.selected = id; lastPublic = id }
        dev.hew7.tv.record.Recordings.paused = privateInUse
    }

    /**
     * Starts adding a provider beside the saved ones: an empty profile becomes the one in use until
     * it connects (then it joins the list) or [discardNew] takes it away. Returns the previous one.
     */
    suspend fun beginNewProfile(): String {
        val previous = profileId
        switchTo(profiles.newId())
        return previous
    }

    /** Drops a provider that was being added and never connected, going back to [previous]. */
    suspend fun discardNew(previous: String) {
        val id = profileId
        addingPrivate = false
        if (profiles.all().any { it.id == id } || isPrivateProvider(id)) return
        switchTo(previous)
        deleteFiles(id)
    }

    private fun deleteFiles(id: String) {
        if (id == Profiles.FIRST) return
        ProviderStore(prefsFiles, sealer, id).clear()
        sqlFiles.delete(Profiles.dbName(id))
        prefsFiles.delete("provider_${id}")
    }

    // ---- Importing a list of playlists ----

    /**
     * Fetches a list of playlists (a CSV file) over https only, through the same guarded network as
     * everything else, and reads at most [dev.hew7.tv.core.provider.m3u.PlaylistCsv.MAX_CHARS] of it.
     */
    suspend fun fetchPlaylistList(url: ProviderUrl): String = withContext(Dispatchers.IO) {
        if (!url.isSecure) throw ProviderException(ProviderError.NOT_ENCRYPTED)
        val client = Network.guarded(RequestPolicy(emptySet())) { url.host }
        val request = okhttp3.Request.Builder().url(url.full()).header("User-Agent", Network.USER_AGENT).build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw ProviderException(ProviderError.CANNOT_CONNECT)
                val source = response.body.source()
                val limit = dev.hew7.tv.core.provider.m3u.PlaylistCsv.MAX_CHARS.toLong() * 4
                source.request(limit)
                source.buffer.readUtf8(minOf(limit, source.buffer.size))
            }
        } catch (e: PolicyBlocked) {
            throw ProviderException(e.error, e)
        } catch (e: java.io.IOException) {
            throw ProviderException(ProviderError.CANNOT_CONNECT, e)
        }
    }

    // ---- Backup and restore ----

    /**
     * Every saved provider (with its login) and the viewer's choices, sealed with [password]
     * (BackupFile). Playlist files picked on this device aren't included (choose them again after a
     * restore); the parental PIN never is.
     */
    suspend fun makeBackup(password: CharArray): ByteArray = withContext(Dispatchers.Default) {
        val providers = dev.hew7.tv.platform.JSONArray()
        val private = privateProviders().map { it.id }.toSet()
        for (p in profiles.all() + privateProviders()) {
            val plain = ProviderStore(prefsFiles, sealer, p.id).exportPlain() ?: continue
            if (dev.hew7.tv.platform.JSONObject(plain).optString("type") == "local") continue
            val choices = AppSettings(prefsFiles).also { it.profile = p.id }.exportProviderChoices()
            val entry = dev.hew7.tv.platform.JSONObject().put("name", p.name).put("kind", p.kind.name).put("provider", plain).put("choices", choices)
            // Private choices travel only in a backup made while a space is open (its owner made it).
            if (openSpace != null) privateSpaces.choices(p.id).takeIf { !it.isEmpty }?.let { c ->
                entry.put("privateChoices", dev.hew7.tv.platform.JSONObject()
                    .put("hg", dev.hew7.tv.platform.JSONArray().apply { c.hiddenGroups.forEach(::put) })
                    .put("lg", dev.hew7.tv.platform.JSONArray().apply { c.lockedGroups.forEach(::put) })
                    .put("hc", dev.hew7.tv.platform.JSONArray().apply { c.hiddenChannels.forEach(::put) })
                    .put("lc", dev.hew7.tv.platform.JSONArray().apply { c.lockedChannels.forEach(::put) }))
            }
            if (p.id in private) entry.put("private", true)
            providers.put(entry)
        }
        val root = dev.hew7.tv.platform.JSONObject().put("hew7tv", 1).put("app", settings.exportAppChoices()).put("providers", providers)
        val plain = root.toString().encodeToByteArray()
        try { BackupFile.seal(plain, password) } finally { plain.fill(0) }
    }

    /**
     * Opens a backup with [password] and adds its providers beside the saved ones (one already saved
     * is left as it is), then puts the choices back. Returns how many providers were added, or null
     * when the file can't be opened (wrong password, changed, or not a backup).
     */
    suspend fun restoreBackup(file: ByteArray, password: CharArray): Int? = withContext(dbThread) {
        val plain = BackupFile.open(file, password) ?: return@withContext null
        val root = runCatching { dev.hew7.tv.platform.JSONObject(plain.decodeToString()) }.getOrNull() ?: return@withContext null
        plain.fill(0)
        if (root.optInt("hew7tv", 0) != 1) return@withContext null
        val existing = (profiles.all() + privateProviders()).mapNotNull { ProviderStore(prefsFiles, sealer, it.id).exportPlain() }.toSet()
        var added = 0
        val list = root.optJSONArray("providers")
        for (i in 0 until minOf(list?.length() ?: 0, Profiles.MAX + PrivateSpaces.MAX_PROVIDERS)) {
            val o = runCatching { list!!.getJSONObject(i) }.getOrNull() ?: continue
            val details = o.optString("provider").takeIf { it.isNotEmpty() && it !in existing } ?: continue
            // A private provider comes back only into an open space; never into the normal list.
            val private = o.optBoolean("private", false)
            if (private && (openSpace?.providers?.size ?: PrivateSpaces.MAX_PROVIDERS) >= PrivateSpaces.MAX_PROVIDERS) continue
            if (!private && profiles.isFull()) continue
            val id = profiles.newId()
            if (!ProviderStore(prefsFiles, sealer, id).importPlain(details)) continue
            val kind = Profile.Kind.entries.firstOrNull { it.name == o.optString("kind") } ?: Profile.Kind.LOGIN
            val profile = Profile(id, Profiles.cleanName(o.optString("name")).ifEmpty { kind.label }, kind)
            if (private) putPrivate(profile) else profiles.put(profile)
            runCatching { AppSettings(prefsFiles).also { it.profile = id }.importProviderChoices(o.getJSONObject("choices")) }
            if (openSpace != null) runCatching {
                val c = o.getJSONObject("privateChoices")
                fun strings(k: String) = c.optJSONArray(k)?.let { a -> (0 until minOf(a.length(), 5000)).map { a.getString(it) } }.orEmpty()
                privateSpaces.editChoices(id) { m ->
                    m.hiddenGroups += strings("hg"); m.lockedGroups += strings("lg"); m.hiddenChannels += strings("hc"); m.lockedChannels += strings("lc")
                }
            }
            added++
        }
        runCatching { settings.importAppChoices(root.getJSONObject("app")) }
        added
    }

    /** How many more providers can be saved beside the one in use. */
    fun freeProfileSlots(): Int = Profiles.MAX - profiles.all().count { it.id != profileId } - 1

    /**
     * Saves each playlist as its own provider without loading it yet (it loads when first opened):
     * the first one becomes the provider in use, the rest join the list. Returns how many were saved.
     */
    suspend fun savePlaylists(playlists: List<Pair<String, ProviderConfig.M3u>>): Int = withContext(dbThread) {
        var saved = 0
        playlists.forEachIndexed { i, (name, config) ->
            val id = if (i == 0) profileId else profiles.newId().takeIf { !profiles.isFull() } ?: return@forEachIndexed
            ProviderStore(prefsFiles, sealer, id).save(config)
            profiles.put(Profile(id, name, Profile.Kind.PLAYLIST))
            if (i == 0) cached = config
            saved++
        }
        saved
    }

    /** A package's servers, main first, with the one in use; null for a single login or playlist. */
    fun packageServers(): PackageServers? = store.loadPackage()

    /** The saved login, to fill in the form when editing it (it stays in memory only). */
    fun savedForEditing(): ProviderConfig? = savedConfig()

    /** True after the parental PIN was entered; the app locks again when it leaves the screen. */
    @Volatile var unlocked = false

    private fun lockActive() = settings.hasPin && !unlocked

    // ---- Private spaces and private hiding and locking ----

    /** The private space open now (its code was typed in Search), if any. */
    @Volatile var openSpace: PrivateSpaces.Space? = null
        private set

    /** True after the lock PIN was entered; the app locks again when it leaves the screen. */
    @Volatile var lockUnlocked = false

    /** Set while a provider being added should join the open private space. */
    @Volatile var addingPrivate = false

    /** True while the provider in use is a private one. */
    @Volatile var privateInUse = false
        private set

    /**
     * Every private provider seen since the app started (memory only), so one is never taken for a
     * normal provider after its space closes, whatever order the closing steps run in.
     */
    private val knownPrivate: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The last provider in use that isn't private, to go back to when the space closes. */
    @Volatile private var lastPublic: String = profileId

    private fun publicFallback(): String =
        lastPublic.takeIf { p -> p == Profiles.FIRST || profiles.all().any { it.id == p } } ?: profiles.all().firstOrNull()?.id ?: Profiles.FIRST

    fun isPrivateProvider(id: String) = openSpace?.has(id) == true

    /** The open space's providers (none while closed). */
    fun privateProviders(): List<Profile> = openSpace?.providers.orEmpty()

    /** Private locks apply while the lock PIN is set, not entered yet, and no space is open. */
    private fun privateLockActive() = openSpace == null && !lockUnlocked && settings.lockPin.isSet

    /** The private choices to apply now: none while a space is open (its owner sees everything). */
    private fun privateNow(): PrivateSpaces.Choices? = if (openSpace == null) privateSpaces.choices(profileId).takeIf { !it.isEmpty } else null

    private fun hiddenKeys(): Set<String> {
        val base = privateNow()?.let { settings.hidden() + it.hiddenGroups } ?: settings.hidden()
        // Adult categories never show in the other sections, open or not: only the Adult section reads them.
        return base + adultKeys()
    }

    private fun lockedKeys(): Set<String> {
        val parental = if (lockActive()) settings.locked() else emptySet()
        return if (privateLockActive()) parental + privateSpaces.choices(profileId).lockedGroups else parental
    }

    // ---- The Adult section: hidden everywhere else, opened with its code in Search and its own PIN ----

    /** Group keys of the categories marked or named for adults, read once per catalogue. */
    @Volatile private var adultCache: Pair<CatalogDb, Set<String>>? = null

    private fun adultKeys(): Set<String> = adultCache?.takeIf { it.first === db }?.second
        ?: db.adultKeys().also { adultCache = db to it }

    @Volatile private var adultOpen = false
    /** When (monotonic clock) the app was last used while the Adult section was open. */
    @Volatile private var adultTouched = 0L

    /** True while the Adult section is open and the app hasn't been left untouched for the chosen time. */
    fun adultUnlocked(): Boolean = adultOpen && System.nanoTime() - adultTouched < settings.adultLockSeconds * 1_000_000_000L

    fun unlockAdult() { adultTouched = System.nanoTime(); adultOpen = true }

    /** The app was used: the auto-lock starts counting again. */
    fun touchAdult() { if (adultOpen && adultUnlocked()) adultTouched = System.nanoTime() }

    fun lockAdult() { adultOpen = false }

    /** True when [groupId] of [kind] is for adults (never in Home, Search or Android TV's rows). */
    fun isAdultGroup(kind: ContentKind, groupId: String?): Boolean = groupId != null &&
        (AppSettings.groupKey(kind, groupId) in adultKeys() || (kind == ContentKind.SERIES && inVideoClub(groupId) && AppSettings.groupKey(ContentKind.MOVIE, groupId) in adultKeys()))

    /**
     * True when a series' [groupId] is a portal's Video Club category: series kept there (as on a MAG
     * box) are watched as series but sit in a films category, so its locks and adult mark apply.
     */
    private fun inVideoClub(groupId: String): Boolean = isPortal() && !groupId.startsWith(dev.hew7.tv.core.provider.stalker.StalkerClient.SERIES_MODULE)

    /** The adult categories of [kind] with everything inside them; none while the section is locked. */
    private fun adultIds(kind: ContentKind): Set<String> = if (!adultUnlocked()) emptySet() else withDescendants(kind, ids(kind, adultKeys()))

    /**
     * The Adult section's categories of [kind], organised for it: adult words taken out of the names
     * (everything here is adult), in name order, and categories sharing a first word or prefix (a
     * language, a studio) gathered into a level of their own. Empty ones are left out (a portal's
     * not yet asked for stay until they're checked).
     */
    suspend fun adultTree(kind: ContentKind): List<CategoryNode> = withContext(dbThread) {
        val ids = adultIds(kind)
        if (ids.isEmpty()) return@withContext emptyList()
        val rows = db.categoryRows(kind).filter { it.id in ids }
            .map { CategoryTree.Row(it.id, AdultCheck.withoutAdultWords(it.name), it.parentId?.takeIf { p -> p in ids }, it.count, it.keep) }
            .sortedBy { it.name.lowercase() }
        CategoryTree.build(rows)
    }

    /** The Adult section's channels: in the categories [groupIds], or in every adult category. */
    suspend fun adultChannels(groupIds: Set<String>? = null): List<LiveChannel> {
        val ids = adultIds(ContentKind.LIVE)
        val wanted = if (groupIds == null) ids else ids.intersect(groupIds)
        if (wanted.isEmpty()) return emptyList()
        return withoutHidden(withContext(dbThread) { db.liveChannelsIn(wanted) })
    }

    /** The Adult section's films or series: in the categories [groupIds], or in every adult category of [kind]. */
    suspend fun adultVod(kind: ContentKind, groupIds: Set<String>? = null, limit: Int = Int.MAX_VALUE): List<VodItem> {
        val ids = adultIds(kind)
        val wanted = if (groupIds == null) ids else ids.intersect(groupIds)
        if (wanted.isEmpty()) return emptyList()
        return withContext(dbThread) { db.vodItemsIn(kind, wanted, limit) }
    }

    /** Adult films and series left part-way, newest first (the Adult section's own Continue Watching). */
    suspend fun adultResume(limit: Int): List<Pair<VodItem, WatchProgress>> {
        if (!adultUnlocked()) return emptyList()
        val out = ArrayList<Pair<VodItem, WatchProgress>>()
        val seen = HashSet<String>()
        for (p in (continueWatching(ContentKind.MOVIE) + continueWatching(ContentKind.SERIES)).sortedByDescending { it.updatedAt }) {
            if (out.size >= limit) break
            if (!seen.add(p.kind.name + ":" + p.itemId)) continue
            val item = vodItem(p.kind, p.itemId) ?: continue
            if (isAdultGroup(p.kind, item.groupId)) out += item to p
        }
        return out
    }

    /** Adult channels watched lately, newest first. */
    suspend fun adultRecentChannels(): List<LiveChannel> {
        if (!adultUnlocked()) return emptyList()
        return withoutHidden(withContext(dbThread) { db.liveChannelsByIds(settings.recentChannels()) }).filter { isAdultGroup(ContentKind.LIVE, it.groupId) }
    }

    private fun hiddenChannelIds(): Set<String> = privateNow()?.let { settings.hiddenChannels() + it.hiddenChannels } ?: settings.hiddenChannels()

    /** True when [channel] needs the lock PIN before it plays. */
    fun isLockedChannel(channel: LiveChannel): Boolean = privateLockActive() && channel.id in privateSpaces.choices(profileId).lockedChannels

    /** True when some group of the provider in use is locked privately and the lock PIN is needed now. */
    fun privateLocksApply(): Boolean = privateLockActive() && privateSpaces.choices(profileId).lockedGroups.isNotEmpty()

    /** True when channel [id] is hidden privately right now (a reminder for it doesn't show). */
    fun isPrivatelyHidden(id: String): Boolean = privateNow()?.hiddenChannels?.contains(id) == true

    /** True when switching to saved provider [id] needs the lock PIN. */
    fun isProviderLocked(id: String): Boolean = privateLockActive() && id in privateSpaces.lockedProviders()

    /** Opens the space [code] belongs to; false (and nothing shown) otherwise. Slow on purpose: call off the main thread. */
    fun openPrivate(code: String): Boolean {
        val space = privateSpaces.open(code) ?: return false
        knownPrivate += space.providers.map { it.id }
        openSpace = space
        return true
    }

    /** Makes (or opens) the space for [code]; false when no more spaces can be made. */
    fun createPrivate(code: String): Boolean {
        val space = privateSpaces.create(code) ?: return false
        knownPrivate += space.providers.map { it.id }
        openSpace = space
        return true
    }

    /**
     * Closes the open space and the lock PIN, and goes back to a provider anyone may see: the last
     * public one in use, or another unlocked one. Returns true when the provider in use changed.
     */
    suspend fun closePrivate(): Boolean {
        openSpace = null
        addingPrivate = false
        lockUnlocked = false
        val before = profileId
        if (privateInUse) switchTo(publicFallback())
        if (isProviderLocked(profileId)) profiles.all().firstOrNull { !isProviderLocked(it.id) }?.let { switchTo(it.id) }
        return profileId != before
    }

    /** Closes everything private straight away, without waiting for the screen (the app is leaving it). */
    fun closePrivateSoon() {
        if (openSpace == null && !lockUnlocked && !privateInUse) return
        openSpace = null
        lockUnlocked = false
        background.launch { closePrivate() }
    }

    private fun putPrivate(profile: Profile) {
        knownPrivate += profile.id
        val space = openSpace ?: return
        openSpace = privateSpaces.save(space, space.providers.filter { it.id != profile.id } + profile)
    }

    /** Moves saved provider [id] into the open space ([private] true) or back to the normal list. */
    fun setProviderPrivate(id: String, private: Boolean) {
        val space = openSpace ?: return
        if (private) {
            val p = profiles.all().firstOrNull { it.id == id } ?: return
            if (id == Profiles.FIRST || space.providers.size >= PrivateSpaces.MAX_PROVIDERS) return
            putPrivate(p)
            profiles.remove(id)
            privateSpaces.setProviderLocked(id, false)
            if (lastPublic == id) lastPublic = profiles.all().firstOrNull()?.id ?: Profiles.FIRST
            if (profiles.selected == id) profiles.selected = lastPublic
            if (id == profileId) privateInUse = true
        } else {
            val p = space.providers.firstOrNull { it.id == id } ?: return
            if (profiles.isFull()) return
            profiles.put(p)
            knownPrivate -= id
            openSpace = privateSpaces.save(space, space.providers.filter { it.id != id })
            if (id == profileId) { privateInUse = false; profiles.selected = id; lastPublic = id }
        }
        dev.hew7.tv.record.Recordings.paused = privateInUse
    }

    /** Changes the open space's code; null when done, else why not. */
    fun changePrivateCode(code: String): String? {
        val space = openSpace ?: return tr("Choose a different code.")
        openSpace = privateSpaces.changeCode(space, code) ?: return tr("Choose a different code.")
        return null
    }

    /** Removes the open space with every provider in it. */
    suspend fun deletePrivateSpace() {
        val space = openSpace ?: return
        for (p in space.providers) remove(p.id)
        openSpace?.let(privateSpaces::delete)
        closePrivate()
    }

    /** The provider in use's private choices (for the private menu). */
    fun privateChoices(): PrivateSpaces.Choices = privateSpaces.choices(profileId)

    fun setGroupPrivate(kind: ContentKind, groupId: String, hide: Boolean? = null, lock: Boolean? = null) {
        val key = AppSettings.groupKey(kind, groupId)
        privateSpaces.editChoices(profileId) { c ->
            hide?.let { if (it) c.hiddenGroups += key else c.hiddenGroups -= key }
            lock?.let { if (it) c.lockedGroups += key else c.lockedGroups -= key }
        }
    }

    fun setChannelPrivate(id: String, hide: Boolean? = null, lock: Boolean? = null) {
        privateSpaces.editChoices(profileId) { c ->
            hide?.let { if (it) c.hiddenChannels += id else c.hiddenChannels -= id }
            lock?.let { if (it) c.lockedChannels += id else c.lockedChannels -= id }
        }
    }

    /** Channels of the provider in use that are privately hidden or locked (for the private menu). */
    suspend fun privateChannels(): List<LiveChannel> {
        val c = privateSpaces.choices(profileId)
        return withContext(dbThread) { db.liveChannelsByIds((c.hiddenChannels + c.lockedChannels).toList()) }
    }

    /** Every group for Settings' parental pages: privately hidden or locked ones are left out while no space is open. */
    suspend fun settingsGroups(kind: ContentKind): List<LiveGroup> {
        // Adult categories are only ever named inside the Adult section.
        val all = allGroups(kind).filterNot { isAdultGroup(kind, it.id) }
        if (openSpace != null) return all
        val c = privateSpaces.choices(profileId)
        val mine = c.hiddenGroups + c.lockedGroups
        return if (mine.isEmpty()) all else all.filter { AppSettings.groupKey(kind, it.id) !in mine }
    }

    /**
     * Group ids of [kind] whose content is left out of lists and search right now. Hiding or locking a
     * category also covers every category the provider puts inside it.
     */
    fun excludedGroups(kind: ContentKind): Set<String> =
        withDescendants(kind, ids(kind, hiddenKeys() + lockedKeys()))

    private fun ids(kind: ContentKind, keys: Set<String>): Set<String> {
        val prefix = "${kind.ordinal}:"
        return keys.filter { it.startsWith(prefix) }.mapTo(HashSet()) { it.removePrefix(prefix) }
    }

    /** Provider parent links per kind, read once per catalog (cleared on reload and on switching provider). */
    @Volatile private var links: Pair<CatalogDb, Map<ContentKind, Map<String, String>>>? = null

    private fun parentLinks(kind: ContentKind): Map<String, String> {
        val current = links?.takeIf { it.first === db }
            ?: (db to ContentKind.entries.associateWith { db.parentLinks(it) }).also { links = it }
        return current.second[kind].orEmpty()
    }

    /** [direct] plus every category that sits (at any depth) inside one of them. */
    private fun withDescendants(kind: ContentKind, direct: Set<String>): Set<String> {
        if (direct.isEmpty()) return direct
        val parents = parentLinks(kind)
        if (parents.isEmpty()) return direct
        val out = HashSet(direct)
        for (child in parents.keys) {
            var at: String? = parents[child]
            var depth = 0
            while (at != null && depth++ < CategoryTree.MAX_DEPTH) {
                if (at in direct) { out += child; break }
                at = parents[at]
            }
        }
        return out
    }

    /**
     * The categories of [kind] as a tree, for the lists: hidden ones (and what's inside them) left out,
     * empty ones too unless something below them has items.
     */
    suspend fun categoryTree(kind: ContentKind): List<CategoryNode> = withContext(dbThread) {
        val hidden = withDescendants(kind, ids(kind, hiddenKeys()))
        // Channels hidden one by one don't count towards their group either.
        val hiddenChannels = if (kind == ContentKind.LIVE) hiddenPerGroup() else emptyMap()
        val mapped = db.categoryRows(kind).map {
            when {
                it.id in hidden -> CategoryTree.Row(it.id, it.name, it.parentId, 0)
                it.id in hiddenChannels -> CategoryTree.Row(it.id, it.name, it.parentId, (it.count - hiddenChannels.getValue(it.id)).coerceAtLeast(0))
                else -> CategoryTree.Row(it.id, it.name, it.parentId, it.count, it.keep)
            }
        }
        CategoryTree.build(mapped)
    }

    /** How many channels hidden one by one each group holds (read on the database thread). */
    private fun hiddenPerGroup(): Map<String?, Int> {
        val ids = hiddenChannelIds()
        if (ids.isEmpty()) return emptyMap()
        return db.liveChannelsByIds(ids.toList()).groupingBy { it.groupId }.eachCount()
    }

    /** Categories of [kind] that need the PIN right now (with everything inside them); empty when unlocked. */
    fun lockedGroups(kind: ContentKind): Set<String> =
        lockedKeys().let { keys -> if (keys.isEmpty()) emptySet() else withDescendants(kind, ids(kind, keys)) }

    /** Channels in a category and everything below it, leaving out hidden and locked ones. */
    suspend fun liveChannelsIn(node: CategoryNode): List<LiveChannel> {
        val wanted = node.ids - excludedGroups(ContentKind.LIVE)
        if (wanted.isEmpty()) return emptyList()
        return withoutHidden(withContext(dbThread) { db.liveChannelsIn(wanted) })
    }

    /** [list] less the channels hidden one by one. */
    private fun withoutHidden(list: List<LiveChannel>): List<LiveChannel> {
        val hidden = hiddenChannelIds()
        return if (hidden.isEmpty()) list else list.filter { it.id !in hidden }
    }

    /** Movies or series in a category and everything below it, leaving out hidden and locked ones. */
    suspend fun vodItemsIn(kind: ContentKind, node: CategoryNode, limit: Int = Int.MAX_VALUE): List<VodItem> {
        val wanted = node.ids - excludedGroups(kind)
        if (wanted.isEmpty()) return emptyList()
        return withContext(dbThread) { db.vodItemsIn(kind, wanted, limit) }
    }

    fun isLockedGroup(kind: ContentKind, groupId: String): Boolean =
        AppSettings.groupKey(kind, groupId) in lockedKeys()

    /** Every group, hidden ones included (for Settings). */
    suspend fun allGroups(kind: ContentKind): List<LiveGroup> = withContext(dbThread) {
        if (kind == ContentKind.LIVE) db.liveGroups() else db.groups(kind)
    }

    /** Groups as the lists show them: hidden ones left out, locked ones marked. */
    private suspend fun visibleGroups(kind: ContentKind): List<LiveGroup> {
        val hidden = hiddenKeys()
        val locked = lockedKeys()
        return allGroups(kind)
            .filter { AppSettings.groupKey(kind, it.id) !in hidden }
            .map { it.copy(locked = AppSettings.groupKey(kind, it.id) in locked) }
    }

    /** How many items "All" shows: everything minus the hidden and locked groups. */
    private suspend fun visibleCount(kind: ContentKind): Int {
        val excluded = excludedGroups(kind)
        val total = withContext(dbThread) { if (kind == ContentKind.LIVE) db.liveCount() else db.count(kind) }
        return total - allGroups(kind).filter { it.id in excluded }.sumOf { it.count }
    }

    suspend fun liveGroups(): List<LiveGroup> = visibleGroups(ContentKind.LIVE)

    suspend fun liveCount(): Int {
        // Less the channels hidden one by one (those in hidden or locked groups are already left out).
        val excluded = excludedGroups(ContentKind.LIVE)
        val hidden = withContext(dbThread) { hiddenPerGroup() }.filterKeys { it == null || it !in excluded }.values.sum()
        return (visibleCount(ContentKind.LIVE) - hidden).coerceAtLeast(0)
    }

    suspend fun liveChannels(groupId: String?): List<LiveChannel> {
        val excluded = excludedGroups(ContentKind.LIVE)
        if (groupId != null && groupId in excluded) return emptyList()
        val list = withoutHidden(withContext(dbThread) { db.liveChannels(groupId) })
        return if (excluded.isEmpty()) list else list.filter { it.groupId == null || it.groupId !in excluded }
    }

    /** Search by name across live channels, movies and series, honouring hidden and locked groups. */
    suspend fun search(text: String): SearchResults {
        val q = text.trim().take(MAX_QUERY)
        if (q.length < 2) return SearchResults(emptyList(), emptyList(), emptyList())
        // A portal's films aren't all here (they come a page at a time), so it's asked as well; never with
        // something shaped like a secret code (a private space's, the Adult section's), which stays on the device.
        val fromPortal = if (isPortal() && q.length >= 3 && !looksLikeCode(q)) portalSearch(q) else emptyList()
        return withContext(dbThread) {
            val live = excludedGroups(ContentKind.LIVE)
            val movies = excludedGroups(ContentKind.MOVIE)
            val series = excludedGroups(ContentKind.SERIES)
            fun vod(kind: ContentKind, excluded: Set<String>) = (db.searchVod(kind, q) + fromPortal.filter { it.kind == kind })
                .distinctBy { it.id }.filter { it.groupId == null || it.groupId !in excluded }.take(SEARCH_RESULTS)
            SearchResults(
                channels = withoutHidden(db.searchLive(q)).filter { it.groupId == null || it.groupId !in live }.take(SEARCH_RESULTS),
                movies = vod(ContentKind.MOVIE, movies),
                series = vod(ContentKind.SERIES, series),
            )
        }
    }

    /** True when [q] has the shape of a code typed in Search (private space, its new-space word, Adult). */
    private fun looksLikeCode(q: String) =
        q == PrivateSpaces.NEW_SPACE_WORD || PrivateSpaces.isValidCode(q) || AppSettings.adultWordIn(q) != null

    fun recentChannelIds(): List<String> = settings.recentChannels()

    /** Favourite and recently watched channels, leaving out hidden or locked groups. */
    suspend fun favouriteChannels(): List<LiveChannel> = channelsByIds(settings.favouriteChannels())

    suspend fun recentChannels(): List<LiveChannel> = channelsByIds(settings.recentChannels())

    private suspend fun channelsByIds(ids: List<String>): List<LiveChannel> {
        val list = withoutHidden(withContext(dbThread) { db.liveChannelsByIds(ids) })
        return list.filter { isVisible(ContentKind.LIVE, it.groupId) }
    }

    // ---- The viewer's own lists, the order of favourites, and channels hidden one by one ----

    fun channelLists(): List<ChannelList> = settings.channelLists()

    /** A list's channels in the viewer's order (hidden ones, and those in hidden or locked groups, left out). */
    suspend fun listChannels(listId: String): List<LiveChannel> =
        channelsByIds(settings.channelLists().firstOrNull { it.id == listId }?.channels.orEmpty())

    fun createList(name: String, first: LiveChannel?): ChannelList? = settings.createList(name, first?.id)

    fun renameList(listId: String, name: String) = settings.renameList(listId, name)

    fun deleteList(listId: String) = settings.deleteList(listId)

    fun setInList(listId: String, channel: LiveChannel, on: Boolean) = settings.setInList(listId, channel.id, on)

    fun moveInList(listId: String, channel: LiveChannel, delta: Int) = settings.moveInList(listId, channel.id, delta)

    fun moveFavourite(channel: LiveChannel, delta: Int) = settings.moveFavourite(channel.id, delta)

    fun setChannelHidden(channel: LiveChannel, hide: Boolean) = settings.setChannelHidden(channel.id, hide)

    fun setChannelHidden(id: String, hide: Boolean) = settings.setChannelHidden(id, hide)

    /** The channels hidden one by one, for Settings to show again. */
    suspend fun hiddenChannelList(): List<LiveChannel> =
        settings.hiddenChannels().toList().let { ids -> withContext(dbThread) { db.liveChannelsByIds(ids) } }

    // ---- Watch Later ----

    private fun laterKey(item: VodItem) = (if (item.kind == ContentKind.SERIES) "s:" else "m:") + item.id

    /** Films and series saved for later, the newest first; ones gone from the provider, hidden or locked are left out. */
    suspend fun watchLater(): List<VodItem> = settings.watchLater().mapNotNull { key ->
        vodItem(if (key.startsWith("s:")) ContentKind.SERIES else ContentKind.MOVIE, key.substring(2))
    }.filter { isVisible(it.kind, it.groupId) }

    fun isWatchLater(item: VodItem): Boolean = laterKey(item) in settings.watchLater()

    fun setWatchLater(item: VodItem, on: Boolean) = settings.setWatchLater(laterKey(item), on)

    fun isFavourite(channel: LiveChannel): Boolean = channel.id in settings.favouriteChannels()

    fun setFavourite(channel: LiveChannel, on: Boolean) = settings.setFavourite(channel.id, on)

    fun addRecentChannel(channel: LiveChannel) = settings.addRecentChannel(channel.id)

    /** True when [item] may be shown now (its group isn't hidden or locked). */
    fun isVisible(kind: ContentKind, groupId: String?): Boolean = groupId == null ||
        (groupId !in excludedGroups(kind) && !(kind == ContentKind.SERIES && inVideoClub(groupId) && groupId in excludedGroups(ContentKind.MOVIE)))

    /**
     * Loads the whole catalog. The login is saved only after everything loaded successfully, so a
     * typo never replaces a working provider.
     */
    suspend fun connect(
        config: ProviderConfig,
        progress: (LoadProgress) -> Unit,
        pkg: PackageServers? = null,
        name: String? = null,
        /** For a background refresh: the provider it was started for. If another is in use by now, nothing happens. */
        onlyFor: String? = null,
    ): LoadSummary = withContext(loadThread) {
        if (onlyFor != null && onlyFor != profileId) throw kotlinx.coroutines.CancellationException("provider changed")
        val hosts = hostsOf(config, pkg)
        val policy = RequestPolicy(if (config.allowInsecure) hosts else emptySet())
        val loader = ProviderLoader(OkHttpFetcher(policy), timeZone()) { id -> files.read(localName(id)) }
        // A package tries its servers in order, main first, moving on only when one is unreachable.
        val order = if (pkg != null && config is ProviderConfig.Xtream) pkg.servers.indices.toList() else listOf(-1)
        var summary: LoadSummary? = null
        loadLock.withLock {
            for ((n, i) in order.withIndex()) {
                val attempt = if (i < 0 || config !is ProviderConfig.Xtream) config else config.withServer(pkg!!.servers[i])
                val writer = db.beginReplace()
                try {
                    // A portal: the client that loads it stays as the session, so nothing signs in again.
                    val session = (attempt as? ProviderConfig.Stalker)?.let { dev.hew7.tv.core.provider.stalker.StalkerClient(OkHttpFetcher(policy), it, timeZone()) }
                    val loaded = if (session != null) loader.loadStalker(session, writer, progress) else loader.load(attempt, writer, progress)
                    if (session != null) newPortalSession = attempt as ProviderConfig.Stalker to session
                    progress(LoadProgress(LoadStep.SAVING, 0))
                    writer.commit(loaded, hostOf(attempt).orEmpty(), attempt.allowInsecure)
                    links = null
                    store.save(attempt, pkg?.let { PackageServers(it.servers, i) })
                    val testGuide = debugGuide.takeIf { AppInfo.debug }
                    store.saveGuideSources(if (testGuide != null) listOf(testGuide) else loaded.guideSources)
                    cached = attempt
                    summary = loaded
                    break
                } catch (e: Throwable) {
                    writer.abort()
                    if (e !is ProviderException || e.error !in SERVER_DOWN || n == order.lastIndex) throw e
                }
            }
        }
        val kind = when {
            pkg != null -> Profile.Kind.PACKAGE
            config is ProviderConfig.M3u -> Profile.Kind.PLAYLIST
            config is ProviderConfig.Stalker -> Profile.Kind.PORTAL
            else -> Profile.Kind.LOGIN
        }
        val existing = (profiles.all() + privateProviders()).firstOrNull { it.id == profileId }?.name
        val profile = Profile(profileId, name?.let(Profiles::cleanName)?.ifEmpty { null } ?: existing ?: (config as? ProviderConfig.LocalPlaylist)?.name ?: hostOf(config).orEmpty(), kind)
        if (privateInUse && openSpace != null) {
            putPrivate(profile)
            addingPrivate = false
        } else {
            profiles.put(profile)
            profiles.selected = profileId
            lastPublic = profileId
        }
        val result = checkNotNull(summary)
        // The guide is extra and can take a minute on a slow TV, so it loads in the background
        // while the channels are already usable; if it fails, the old guide stays.
        guideJob?.cancel()
        guideJob = background.launch { loadGuide(policy) }
        adultCache = null
        portalClient = newPortalSession?.takeIf { it.first === cached }
        newPortalSession = null
        if (config is ProviderConfig.Stalker) {
            withContext(dbThread) { db.markPortalCategories() }
            keepPortalAlive()
        }
        result
    }

    // ---- A portal's films and series, a page at a time (as a MAG box) ----

    /** The signed-in portal, kept between pages so each isn't a new sign-in; one request at a time. */
    @Volatile private var portalClient: Pair<ProviderConfig.Stalker, dev.hew7.tv.core.provider.stalker.StalkerClient>? = null
    /** The session a load just signed in with, kept once the load is saved. */
    @Volatile private var newPortalSession: Pair<ProviderConfig.Stalker, dev.hew7.tv.core.provider.stalker.StalkerClient>? = null
    private val portalLock = Mutex()
    /** When the session was last used (monotonic), so the keep-alive stops once nobody's watching or browsing. */
    @Volatile private var portalUsedAt = 0L
    @Volatile private var keepAliveJob: Job? = null

    /**
     * While the portal is in use, a keep-alive every [KEEP_ALIVE_MS] (as a MAG box sends), so the
     * session doesn't lapse and need a new sign-in; it stops after [KEEP_ALIVE_IDLE_MS] unused.
     */
    private fun keepPortalAlive() {
        portalUsedAt = System.nanoTime()
        if (keepAliveJob?.isActive == true) return
        keepAliveJob = background.launch {
            while (portalClient != null && System.nanoTime() - portalUsedAt < KEEP_ALIVE_IDLE_MS * 1_000_000) {
                delay(KEEP_ALIVE_MS)
                runCatching { withPortal(use = false) { it.keepAlive() } }.getOrNull()?.let { m ->
                    // Each message once ever, even when the portal sends it again (under a new number too).
                    if (settings.firstTimeMessage(m.id, m.text)) portalMessage.value = m
                }
            }
        }
    }

    /** A message from the provider to show (sent through the portal), until it's dismissed. */
    val portalMessage = kotlinx.coroutines.flow.MutableStateFlow<dev.hew7.tv.core.provider.stalker.PortalMessage?>(null)

    suspend fun portalAccount(): dev.hew7.tv.core.provider.stalker.PortalAccount? = runCatching { withPortal { it.accountDetails() } }.getOrNull()

    suspend fun portalLanguages(): List<dev.hew7.tv.core.provider.stalker.PortalLanguage> = runCatching { withPortal { it.languages() } }.getOrNull().orEmpty()

    suspend fun setPortalLanguage(code: String): Boolean = runCatching { withPortal { it.setLanguage(code) } }.getOrNull() == true

    /** The MAG model the portal took this time; null when it can't be reached. */
    suspend fun portalModelInUse(): String? = runCatching { withPortal { it.modelName } }.getOrNull()

    /** Signs in as [model] first from now on (null: newest first); the next portal call signs in afresh. */
    fun setPortalModel(model: String?) {
        val config = savedConfig() as? ProviderConfig.Stalker ?: return
        if (model != null && model !in dev.hew7.tv.core.provider.stalker.StalkerClient.MODEL_NAMES) return
        val updated = config.copy(model = model)
        store.save(updated, store.loadPackage())
        cached = updated
        portalClient = null
    }

    /** True when some channel keeps an archive: a quick look, for whether TV Archive shows. */
    suspend fun hasArchive(): Boolean = withContext(dbThread) { db.hasArchive() }

    /** A portal's channels with a TV Archive (not radio; hidden, locked and adult ones left out). */
    suspend fun archiveChannels(): List<LiveChannel> =
        liveChannels(null).filter { it.archiveDays > 0 && it.groupId != dev.hew7.tv.core.provider.stalker.StalkerClient.RADIO_GROUP }

    /** [channel]'s programmes on [date] ("2026-11-29") from the portal's TV Archive; null when it couldn't be read. */
    suspend fun archiveDay(channel: LiveChannel, date: String): List<dev.hew7.tv.core.provider.stalker.ArchiveProgramme>? =
        runCatching { withPortal { it.archiveDay(channel.id, date) } }.getOrNull()

    /** How [programme] plays (its locator); null when the provider isn't a portal. */
    suspend fun archiveLocator(programme: dev.hew7.tv.core.provider.stalker.ArchiveProgramme): StreamLocator? =
        withPortal(use = false) { it.archiveLocator(programme) }

    // ---- Smart Auto: which version of a title plays ----

    /** The versions [locator]'s film or episode has (a portal lists several for some titles); empty otherwise. */
    suspend fun versions(locator: StreamLocator): List<dev.hew7.tv.core.provider.TitleVersion> =
        (locator as? StreamLocator.Stalker)?.let { l -> runCatching { withPortal { it.versions(l) } }.getOrNull() }.orEmpty()

    /** The address to play [version]; null when the portal links none. */
    suspend fun versionAddress(version: dev.hew7.tv.core.provider.TitleVersion): ProviderUrl? =
        runCatching { withPortal { it.versionAddress(version) } }.getOrNull()

    /** [versions] best first for this device and provider (see VersionPicker). */
    fun orderVersions(versions: List<dev.hew7.tv.core.provider.TitleVersion>, ability: dev.hew7.tv.core.provider.DeviceAbility) =
        dev.hew7.tv.core.provider.VersionPicker.order(versions, ability, settings.lastSpeedMbps, settings.audioLanguage, settings.versionScores())

    /** A version went well (picked by hand) or badly (failed, kept stalling): remembered for next time. */
    fun noteVersion(version: dev.hew7.tv.core.provider.TitleVersion, delta: Int) =
        settings.adjustVersion(dev.hew7.tv.core.provider.VersionPicker.kind(version.label), delta)

    /** How fast video arrived just now (bits a second), remembered for this provider. */
    fun noteSpeed(bitsPerSecond: Long) { if (bitsPerSecond > 0) settings.lastSpeedMbps = bitsPerSecond / 1_000_000.0 }

    /** A portal's sections and their counts so far, for the provider page; null when it isn't a portal. */
    suspend fun portalCounts(): PortalCounts? =
        if (!isPortal()) null else withContext(dbThread) { db.portalCounts(dev.hew7.tv.core.provider.stalker.StalkerClient.RADIO_GROUP) }

    /** The device identity the portal knows this app by, for Settings; null when the provider isn't a portal. */
    fun portalIdentity(): ProviderConfig.Stalker? = savedConfig() as? ProviderConfig.Stalker

    /** Goes up as a portal's pages come in, so the film and series screens read their lists again. */
    val portalVersion = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** True when the provider in use is a portal, whose films and series come a page at a time. */
    fun isPortal(): Boolean = savedConfig() is ProviderConfig.Stalker

    private suspend fun <T> withPortal(use: Boolean = true, block: suspend (dev.hew7.tv.core.provider.stalker.StalkerClient) -> T): T? {
        val config = savedConfig() as? ProviderConfig.Stalker ?: return null
        if (use) keepPortalAlive()
        return portalLock.withLock {
            withContext(Dispatchers.IO) {
                val client = portalClient?.takeIf { it.first === config }?.second
                    ?: dev.hew7.tv.core.provider.stalker.StalkerClient(OkHttpFetcher(catalogPolicy()), config, timeZone()).also {
                        it.signIn()
                        portalClient = config to it
                    }
                try {
                    block(client)
                } catch (e: ProviderException) {
                    // A broken session signs in afresh next time.
                    portalClient = null
                    throw e
                }
            }
        }
    }

    /**
     * Asks the portal for more of [kind] in the category [groupIds] (its first that still has
     * pages; null for "All"): pages come until at least one title of [kind] arrives, or there are no
     * more. Returns true when something was added.
     */
    suspend fun portalMore(kind: ContentKind, groupIds: Collection<String>?): Boolean {
        if (!isPortal()) return false
        val source: Pair<ContentKind, String> = if (groupIds == null) kind to CatalogDb.ALL_ID else {
            groupIds.firstNotNullOfOrNull { id -> pagingSource(kind, id)?.takeIf { (k, i) -> withContext(dbThread) { db.paging(k, i) }?.next != 0 } } ?: return false
        }
        var added = false
        for (n in 0 until PAGES_PER_ASK) {
            val (sourceKind, id) = source
            val next = withContext(dbThread) { if (id == CatalogDb.ALL_ID) db.allPaging(sourceKind) else db.paging(sourceKind, id)?.next ?: 0 }
            if (next == 0) break
            val page = runCatching { withPortal { it.vodPage(id, next) } }.getOrNull() ?: break
            withContext(dbThread) { db.addPage(sourceKind, id, page.items, page.total, if (page.hasMore) next + 1 else 0) }
            adultCache = null
            if (page.items.any { it.kind == kind }) { added = true; break }
            if (!page.hasMore) break
        }
        if (added) portalVersion.value++
        return added
    }

    /**
     * Asks the portal for the first page of each of [ids] (categories of [kind] never asked before),
     * one at a time over the one session, so empty ones are known and drop out of the lists.
     */
    suspend fun checkPortalCategories(kind: ContentKind, ids: List<String>) {
        if (!isPortal()) return
        var changed = false
        for (id in ids) {
            val (sourceKind, sid) = pagingSource(kind, id) ?: continue
            val p = withContext(dbThread) { db.paging(sourceKind, sid) } ?: continue
            if (p.total != null || p.next != 1) continue
            val page = runCatching { withPortal { it.vodPage(sid, 1) } }.getOrNull() ?: continue
            withContext(dbThread) { db.addPage(sourceKind, sid, page.items, page.total, if (page.hasMore) 2 else 0) }
            changed = true
        }
        if (changed) { adultCache = null; portalVersion.value++ }
    }

    /** Which portal category to page for [kind]'s category [id]: a series module one, or the films category it came from. */
    private suspend fun pagingSource(kind: ContentKind, id: String): Pair<ContentKind, String>? = withContext(dbThread) {
        when {
            kind == ContentKind.SERIES && id.startsWith(dev.hew7.tv.core.provider.stalker.StalkerClient.SERIES_MODULE) -> ContentKind.SERIES to id
            db.paging(ContentKind.MOVIE, id) != null -> ContentKind.MOVIE to id
            else -> null
        }
    }

    /** Films and series matching [text] from the portal itself, kept so they can be opened and resumed. */
    private suspend fun portalSearch(text: String): List<VodItem> {
        val found = runCatching { withPortal { it.vodSearch(text) } }.getOrNull().orEmpty()
        if (found.isEmpty()) return emptyList()
        withContext(dbThread) { db.addPage(ContentKind.MOVIE, CatalogDb.SEARCH_ID, found, 0, 0) }
            adultCache = null
        return withContext(dbThread) { found.mapNotNull { db.vodItem(it.kind, it.id) } }
    }

    // ---- Movies and series ----

    suspend fun groups(kind: ContentKind): List<LiveGroup> = visibleGroups(kind)

    suspend fun count(kind: ContentKind): Int = visibleCount(kind)

    suspend fun vodItems(kind: ContentKind, groupId: String?, limit: Int = Int.MAX_VALUE): List<VodItem> {
        val excluded = excludedGroups(kind)
        if (groupId != null && groupId in excluded) return emptyList()
        // Only as many as asked for are read (Home wants 20, not the whole catalogue); with hidden groups, enough to filter.
        val list = withContext(dbThread) { db.vodItems(kind, groupId, if (excluded.isEmpty()) limit else Int.MAX_VALUE) }
        return (if (excluded.isEmpty()) list else list.filter { it.groupId == null || it.groupId !in excluded }).take(limit)
    }

    /**
     * The film or series [id]. A portal's series kept in Video Club are stored with the films, so a
     * series looked up from its watch history is found there too (and still opens as a series).
     */
    suspend fun vodItem(kind: ContentKind, id: String): VodItem? = withContext(dbThread) {
        db.vodItem(kind, id) ?: if (kind == ContentKind.SERIES && isPortal()) db.vodItem(ContentKind.MOVIE, id)?.takeIf { it.locator == null }?.copy(kind = ContentKind.SERIES) else null
    }

    /** Extra movie information from an Xtream provider; null for playlists, which have none. */
    suspend fun movieDetails(item: VodItem): Details? {
        val config = savedConfig() as? ProviderConfig.Xtream ?: return null
        return withContext(Dispatchers.IO) { ProviderLoader(OkHttpFetcher(catalogPolicy())).movieDetails(config, item.id) }
    }

    /** Seasons and episodes of an Xtream or portal series. */
    suspend fun seriesDetails(item: VodItem): SeriesDetails? {
        val loader = ProviderLoader(OkHttpFetcher(catalogPolicy()), timeZone())
        return when (val config = savedConfig()) {
            is ProviderConfig.Xtream -> withContext(Dispatchers.IO) { loader.seriesDetails(config, item.id) }
            is ProviderConfig.Stalker -> withPortal { it.seriesDetails(item.id) }
            else -> null
        }?.inOrder()
    }

    // Outlives the screens, so a resume point is still saved while the player is closing.
    // Work nobody waits on (guide refreshes): a failure there, e.g. a busy database, is dropped, never
    // passed up to crash the app; the next refresh tries again.
    private val background = CoroutineScope(SupervisorJob() + dbThread + CoroutineExceptionHandler { _, _ -> })

    /** One catalogue load at a time (a background one and one asked for could otherwise overlap). */
    private val loadLock = Mutex()

    /** The guide download started by the last connect, while it runs. */
    @Volatile private var guideJob: Job? = null

    /**
     * Records how far [key] was watched. Very early stops aren't kept, and anything watched to
     * (nearly) the end is treated as finished and removed.
     */
    fun recordProgress(p: WatchProgress) {
        // A past programme (catch-up) isn't a film or episode to come back to.
        if (p.kind == ContentKind.LIVE) return
        background.launch {
            // A save that can't be made (the database busy for too long) loses one resume point,
            // never the app: this scope outlives the screens and has no one to report to.
            runCatching {
                when {
                    p.durationMs > 0 && p.positionMs >= p.durationMs * 95 / 100 -> {
                        db.removeProgress(p.key)
                        // A film or episode seen to the end shows as watched (a ✓ on its poster or row).
                        settings.setWatched(listOf(p.key), true)
                    }
                    p.positionMs < 30_000 -> Unit
                    else -> db.saveProgress(p)
                }
            }
        }
    }

    suspend fun removeProgress(key: String) = withContext(dbThread) { db.removeProgress(key) }

    /** Takes a film, or a whole series, out of Continue Watching; it then plays from the start. */
    suspend fun forgetWatching(kind: ContentKind, itemId: String) = withContext(dbThread) { db.removeItemProgress(kind, itemId) }

    suspend fun progress(key: String): WatchProgress? = withContext(dbThread) { db.progress(key) }

    /** Films watched to the end or marked so, by id. */
    fun watchedFilms(): Set<String> = settings.watched().mapNotNullTo(HashSet()) { k -> k.removePrefix("m:").takeIf { k.startsWith("m:") } }

    /** Marks film [id] watched (which drops its resume point) or not watched. */
    suspend fun markFilmWatched(id: String, on: Boolean) {
        settings.setWatched(listOf("m:$id"), on)
        if (on) withContext(dbThread) { db.removeProgress("m:$id") }
    }

    /** [seriesId]'s episodes watched to the end or marked so, by resume key. */
    fun watchedEpisodes(seriesId: String): Set<String> = settings.watched().filterTo(HashSet()) { it.startsWith("e:$seriesId:") }

    /** Marks episodes ([keys], all of [seriesId]) watched, which also drops their resume points, or not watched. */
    suspend fun markWatched(seriesId: String, keys: List<String>, on: Boolean) {
        val mine = keys.filter { it.startsWith("e:$seriesId:") }
        settings.setWatched(mine, on)
        if (on) withContext(dbThread) { mine.forEach { db.removeProgress(it) } }
    }

    suspend fun seriesProgress(seriesId: String): Map<String, WatchProgress> = withContext(dbThread) { db.seriesProgress(seriesId) }

    suspend fun continueWatching(kind: ContentKind): List<WatchProgress> = withContext(dbThread) { db.continueWatching(kind) }

    // ---- TV guide ----

    private val guideLock = Mutex()

    suspend fun guideStatus(): GuideStatus? = withContext(dbThread) { db.guideStatus() }

    /** Fetches the guide again if it's older than [GUIDE_MAX_AGE_MS] (and the last try wasn't just now). */
    suspend fun refreshGuideIfOld(): Boolean {
        if (savedConfig() == null) return false
        afterStartUp()
        val status = guideStatus()
        val now = System.currentTimeMillis()
        // A portal's own guide covers only the next few hours, so it's read again more often.
        val maxAge = if (portalGuide()) PORTAL_GUIDE_MAX_AGE_MS else GUIDE_MAX_AGE_MS
        val fresh = status?.loadedAt?.let { now - it < maxAge } == true
        val triedRecently = status?.lastAttempt?.let { now - it < GUIDE_RETRY_MS } == true
        if (fresh || triedRecently) return false
        return loadGuide(catalogPolicy())
    }

    /** Downloads the guide and swaps it in. Returns false (keeping the old guide) if it failed. */
    private suspend fun loadGuide(policy: RequestPolicy, progress: (Int) -> Unit = {}): Boolean = guideLock.withLock {
        // Its own thread: a background guide refresh takes minutes, and the screens' queries on
        // dbThread keep reading the previous guide meanwhile (the database runs in WAL mode).
        withContext(guideThread) {
            val sources = store.loadGuideSources()
            if (sources.isEmpty() && portalGuide()) return@withContext loadPortalGuide()
            if (sources.isEmpty()) {
                db.recordGuideFailure("NO_GUIDE")
                return@withContext false
            }
            val now = System.currentTimeMillis() / 1000
            var writer: CatalogDb.GuideWriter? = null
            try {
                writer = db.beginGuide()
                val summary = GuideLoader(OkHttpFetcher(policy)).load(sources, writer, now - GUIDE_PAST_S, now + GUIDE_FUTURE_S, progress)
                writer.commit(summary)
                true
            } catch (e: ProviderException) {
                writer?.abort()
                runCatching { db.recordGuideFailure(e.error.name) }
                false
            } catch (e: Throwable) {
                runCatching { writer?.abort() }
                if (e is CancellationException) throw e
                runCatching { db.recordGuideFailure(ProviderError.BAD_RESPONSE.name) }
                false
            }
        }
    }

    /** True when the guide comes from the portal itself (a portal with no guide address added). */
    private fun portalGuide() = isPortal() && store.loadGuideSources().isEmpty()

    /** The portal's own guide, swapped in like any other; the old one stays if it fails. */
    private suspend fun loadPortalGuide(): Boolean {
        var writer: CatalogDb.GuideWriter? = null
        return try {
            val w = db.beginGuide().also { writer = it }
            val named = HashSet<String>()
            // Each channel's key is listed once (its programmes are matched to the channel by it).
            val count = withPortal(use = false) { it.guide(PORTAL_GUIDE_HOURS) { p -> w.programme(p); if (named.add(p.channel)) w.channelName(p.channel, p.channel) } } ?: 0
            if (count == 0) { w.abort(); db.recordGuideFailure("NO_GUIDE"); false }
            else { w.commit(dev.hew7.tv.core.guide.GuideSummary(0, count, 0)); true }
        } catch (e: CancellationException) {
            runCatching { writer?.abort() }
            throw e
        } catch (e: Exception) {
            runCatching { writer?.abort() }
            runCatching { db.recordGuideFailure((e as? ProviderException)?.error?.name ?: ProviderError.BAD_RESPONSE.name) }
            false
        }
    }

    suspend fun nowAndNext(channel: LiveChannel): List<GuideEntry> =
        withContext(dbThread) { db.nowAndNext(channel.id, nowSeconds()) }

    suspend fun nowPlaying(channels: List<LiveChannel>): Map<String, GuideEntry> =
        withContext(dbThread) { db.nowPlaying(channels.map { it.id }, nowSeconds()) }

    suspend fun programmes(channels: List<LiveChannel>, from: Long, until: Long): Map<String, List<GuideEntry>> =
        withContext(dbThread) { db.programmes(channels.map { it.id }, from, until) }

    suspend fun liveChannel(id: String): LiveChannel? = withContext(dbThread) { db.liveChannel(id) }

    suspend fun addReminder(r: Reminder) = withContext(dbThread) { db.addReminder(r) }

    suspend fun removeReminder(r: Reminder) = withContext(dbThread) { db.removeReminder(r.itemId, r.start) }

    suspend fun reminders(): List<Reminder> = withContext(dbThread) {
        db.pruneReminders(nowSeconds())
        db.reminders()
    }

    private fun catalogPolicy(): RequestPolicy {
        val config = savedConfig()
        return RequestPolicy(if (config?.allowInsecure == true) hostsOf(config, store.loadPackage()) else emptySet())
    }

    /**
     * Copies a playlist file the viewer picked into the app's own storage and returns it as a
     * provider (connected like any other). Refused when it's too big or doesn't look like a playlist;
     * then nothing is kept.
     */
    suspend fun importPlaylist(picked: PickedFile): ProviderConfig.LocalPlaylist = withContext(Dispatchers.IO) {
        val id = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val name = localName(id)
        val ok = runCatching { picked.open().use { files.write(name, it, MAX_LOCAL_PLAYLIST) } }.getOrDefault(false)
        if (!ok) throw ProviderException(ProviderError.TOO_MANY_ITEMS)
        // A playlist starts with #EXTM3U (or, in loose ones, an #EXTINF line near the top).
        val head = runCatching { files.read(name)?.use { okio.Buffer().also { b -> it.read(b, 4096) }.readUtf8() } }.getOrNull().orEmpty()
        if (!head.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U") && "#EXTINF" !in head) {
            files.delete(name)
            throw ProviderException(ProviderError.NOT_A_PLAYLIST)
        }
        ProviderConfig.LocalPlaylist(id, dev.hew7.tv.core.security.cleanText(picked.name, 80) ?: "Playlist file")
    }

    /**
     * Removes the provider in use, with its catalog and choices. Another saved one, if any, takes
     * its place; returns false when none is left.
     */
    suspend fun forget(): Boolean {
        val id = profileId
        // Logging out: a portal's session ends now. Portals have no log-out call, so the keep-alive stops
        // and the session is dropped; the portal frees the device after its own short timeout.
        keepAliveJob?.cancel()
        portalClient = null
        newPortalSession = null
        // A picked playlist's private copy goes with it.
        (savedConfig() as? ProviderConfig.LocalPlaylist)?.let { runCatching { files.delete(localName(it.fileId)) } }
        withContext(dbThread) {
            // A guide still loading for this provider is stopped first (it then rolls back).
            guideJob?.cancelAndJoin()
            store.clear()
            cached = null
            db.clear()
            settings.clearProviderChoices()
        }
        privateSpaces.forget(id)
        if (isPrivateProvider(id)) {
            openSpace?.let { space -> openSpace = privateSpaces.save(space, space.providers.filter { it.id != id }) }
            switchTo(publicFallback())
            deleteFiles(id)
            return true
        }
        profiles.remove(id)
        val next = profiles.all().firstOrNull() ?: return false
        switchTo(next.id)
        deleteFiles(id)
        return true
    }

    /** Removes a saved provider that isn't the one in use. */
    suspend fun remove(id: String) {
        if (id == profileId) { forget(); return }
        val previous = profileId
        switchTo(id)
        forget()
        if (profiles.all().any { it.id == previous } || isPrivateProvider(previous)) switchTo(previous)
    }

    // ---- Package servers ----

    /**
     * After a stream failed on a package: moves to its next server (wrapping round) and returns true,
     * unless every server has now been tried since the last one that worked ([tried] counts them).
     */
    fun nextServer(tried: Int): Boolean {
        val pkg = store.loadPackage() ?: return false
        val config = savedConfig() as? ProviderConfig.Xtream ?: return false
        if (tried >= pkg.servers.size - 1) return false
        useServer(config, pkg, (pkg.active + 1) % pkg.servers.size)
        return true
    }

    /**
     * When a package runs on a backup server, checks whether the main one answers again and, if it
     * does, goes back to it. Returns true if it switched.
     */
    suspend fun returnToMainServer(): Boolean {
        val pkg = store.loadPackage() ?: return false
        val config = savedConfig() as? ProviderConfig.Xtream ?: return false
        if (pkg.active == 0) return false
        val main = config.withServer(pkg.servers[0])
        val ok = withContext(Dispatchers.IO) {
            runCatching { ProviderLoader(OkHttpFetcher(catalogPolicy())).checkXtream(main) }.isSuccess
        }
        if (ok) useServer(config, pkg, 0)
        return ok
    }

    private fun useServer(config: ProviderConfig.Xtream, pkg: PackageServers, index: Int) {
        val updated = config.withServer(pkg.servers[index])
        store.save(updated, PackageServers(pkg.servers, index))
        cached = updated
    }

    /**
     * Where to play [locator] from. Built only now, from the encrypted login; a portal is asked for
     * a fresh address (valid for this session only).
     */
    /**
     * A past programme to play from [channel]'s archive (catch-up), or null when the channel has none,
     * the programme isn't over or is older than the archive, or this kind of provider can't.
     */
    suspend fun catchUpFor(channel: LiveChannel, start: Long, stop: Long): StreamLocator.CatchUp? {
        val now = System.currentTimeMillis() / 1000
        if (!CatchUp.available(channel.archiveDays, start, stop, now)) return null
        return when (val live = channel.locator) {
            is StreamLocator.Xtream -> StreamLocator.CatchUp(live, start, stop, withContext(dbThread) { db.serverTimeZone() }, null)
            is StreamLocator.Direct -> channel.catchUp?.let { StreamLocator.CatchUp(live, start, stop, null, it) }
            else -> null
        }
    }

    suspend fun streamAddress(locator: StreamLocator, liveExtension: String): ProviderUrl? {
        val config = savedConfig() ?: return null
        if (locator is StreamLocator.Stalker) {
            val portal = config as? ProviderConfig.Stalker ?: return null
            return withContext(Dispatchers.IO) {
                runCatching { withPortal { it.playAddress(locator) } ?: throw ProviderException(ProviderError.BAD_RESPONSE) }.getOrNull()
            }
        }
        return runCatching { StreamAddress.of(config, locator, liveExtension) }.getOrNull()
    }

    /**
     * What a channel's YouTube link plays, for YouTube's embedded player: taken from the address, or
     * (for a youtube.com/@name/live link, or one that redirects to YouTube) from the canonical address
     * on the page it opens. Null when it isn't YouTube. Fetched under the video rules, and only the
     * page's first part is read.
     */
    suspend fun youTubeTarget(url: ProviderUrl): YouTubeTarget? {
        YouTubeLink.parse(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url.full()).header("User-Agent", Network.USER_AGENT).build()
                Network.guarded(mediaPolicy()) { url.host }.newCall(request).execute().use { response ->
                    val final = (ProviderUrl.parse(response.request.url.toString()) as? UrlCheck.Valid)?.url
                    if (final == null || !YouTubeLink.isYouTube(final.host)) return@use null
                    YouTubeLink.parse(final) ?: run {
                        val source = response.body.source()
                        source.request(YOUTUBE_PAGE_MAX)
                        val html = source.buffer.readUtf8(minOf(source.buffer.size, YOUTUBE_PAGE_MAX))
                        YouTubeLink.canonical(html)
                            ?.let { (ProviderUrl.parse(it) as? UrlCheck.Valid)?.url }
                            ?.let(YouTubeLink::parse)
                    }
                }
            }.getOrNull()
        }
    }

    /** The rules for video and logos: plain http only if the viewer agreed for this provider. */
    fun mediaPolicy(): RequestPolicy {
        val config = savedConfig()
        val insecure = config?.allowInsecure == true
        return RequestPolicy(if (insecure) hostsOf(config, store.loadPackage()) else emptySet(), cleartextEverywhere = insecure)
    }

    /** True when the provider itself is on the home network (e.g. a home media server). */
    fun providerIsLocal(): Boolean = savedConfig()?.let(::hostOf)?.let(RequestPolicy::isLocalAddress) == true

    /** The viewer agreed, after a warning, that this provider's video may come over plain http. */
    fun allowInsecureMedia() {
        val config = savedConfig() ?: return
        val updated = when (config) {
            is ProviderConfig.Xtream -> ProviderConfig.Xtream(config.server, config.username, config.password, allowInsecure = true)
            is ProviderConfig.M3u -> ProviderConfig.M3u(config.playlist, allowInsecure = true)
            is ProviderConfig.Stalker -> config.copy(allowInsecure = true)
            is ProviderConfig.LocalPlaylist -> ProviderConfig.LocalPlaylist(config.fileId, config.name, allowInsecure = true)
        }
        store.save(updated, store.loadPackage())
        cached = updated
    }

    companion object {
        /** How long a portal's first load reads films and series before the app opens (the rest follows in the background). */

        /** How long after the app opens refreshes wait, so the home screen comes first. */
        const val START_QUIET_MS = 30_000L

        /** How much of a YouTube page is read for its canonical address (it's near the top). */
        private const val YOUTUBE_PAGE_MAX = 1_500_000L

        /** Loading threads run below normal priority (Android maps it to a background nice level). */
        private const val BACKGROUND_PRIORITY = Thread.NORM_PRIORITY - 2

        @Volatile private var instance: ProviderRepository? = null

        /** The repository, if a system's app has started it. */
        val existing: ProviderRepository? get() = instance

        /** Starts the one repository for this app on [platform] (each system's app calls this once). */
        fun start(platform: Platform): ProviderRepository =
            instance ?: synchronized(this) { instance ?: ProviderRepository(platform).also { instance = it } }

        private const val MAX_QUERY = 60
        private const val SEARCH_RESULTS = 40
        private const val GUIDE_MAX_AGE_MS = 12 * 3600_000L
        /** A portal's guide: the next this-many hours, read again after two. */
        private const val PORTAL_GUIDE_HOURS = 4
        private const val PORTAL_GUIDE_MAX_AGE_MS = 2 * 3600_000L
        private const val GUIDE_RETRY_MS = 30 * 60_000L
        // Three days back, for catch-up (most archives); more would make the guide heavy on budget TVs.
        private const val GUIDE_PAST_S = 3 * 86_400L
        private const val GUIDE_FUTURE_S = 7 * 86_400L

        fun nowSeconds() = System.currentTimeMillis() / 1000

        /** Errors that mean "this server is down", after which a package tries its next one. */
        private val SERVER_DOWN = setOf(ProviderError.CANNOT_CONNECT, ProviderError.TIMEOUT, ProviderError.SERVER_ERROR)

        /** Every host the provider uses: for a package, all its servers. */
        fun hostsOf(config: ProviderConfig?, pkg: PackageServers?): Set<String> =
            (listOfNotNull(config?.let(::hostOf)) + pkg?.servers?.map { it.host }.orEmpty()).toSet()

        /** What a portal is told the TV's time zone is (Stalker portals ask for it). */
        private fun timeZone(): String = java.util.TimeZone.getDefault().id

        /** A MAG box's keep-alive interval, and how long an unused session is kept alive. */
        private const val KEEP_ALIVE_MS = 120_000L
        private const val KEEP_ALIVE_IDLE_MS = 15 * 60_000L

        /** Pages asked for at most when the screen wants more of one kind (a category may hold mostly the other). */
        private const val PAGES_PER_ASK = 4

        private fun ProviderConfig.Xtream.withServer(server: ProviderUrl) =
            ProviderConfig.Xtream(server, username, password, allowInsecure)

        fun hostOf(config: ProviderConfig): String? = when (config) {
            is ProviderConfig.Xtream -> config.server.host
            is ProviderConfig.M3u -> runCatching { ProviderLoader.parsePlaylistUrl(config.playlist.reveal()).host }.getOrNull()
            is ProviderConfig.Stalker -> config.portal.host
            // Nothing fetched: a picked file's copy is read from the app's own storage.
            is ProviderConfig.LocalPlaylist -> null
        }

        /** The private copy of a picked playlist. */
        fun localName(fileId: String) = "playlist-${fileId}.m3u"

        /** Largest playlist file taken (big enough for any real list, small enough for a budget TV's storage). */
        const val MAX_LOCAL_PLAYLIST = 64L * 1024 * 1024
    }
}
