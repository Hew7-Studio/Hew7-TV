package dev.hew7.tv.data

import dev.hew7.tv.core.provider.CatchUp
import dev.hew7.tv.platform.SqlCursor
import dev.hew7.tv.platform.SqlDatabase
import dev.hew7.tv.platform.SqlFiles
import dev.hew7.tv.platform.SqlSchema
import dev.hew7.tv.platform.SqlStatement
import dev.hew7.tv.platform.getStringOrNull
import dev.hew7.tv.platform.transaction
import dev.hew7.tv.core.provider.CategoryTree
import dev.hew7.tv.core.guide.GuideSink
import dev.hew7.tv.core.guide.GuideSummary
import dev.hew7.tv.core.guide.Programme
import dev.hew7.tv.core.guide.guideKey
import dev.hew7.tv.core.guide.nameKey
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.CatalogItem
import dev.hew7.tv.core.provider.CatalogSink
import dev.hew7.tv.core.provider.Category
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.LoadSummary
import dev.hew7.tv.core.provider.StreamLocator

/**
 * The provider's catalog, stored in the app's private database. Every value goes in through bound
 * parameters (never pasted into SQL text), and deleted rows are overwritten on disk, since M3U
 * stream addresses can contain the login.
 *
 * A reload writes into fresh tables and swaps them in at the end in one transaction, so a failed
 * or cancelled reload leaves the previous catalog untouched.
 */
class CatalogDb(files: SqlFiles, name: String = "catalog.db") {

    private val schema = object : SqlSchema {
        override val version = VERSION
        override fun onConfigure(db: SqlDatabase) = this@CatalogDb.onConfigure(db)
        override fun onCreate(db: SqlDatabase) = this@CatalogDb.onCreate(db)
        override fun onUpgrade(db: SqlDatabase, oldVersion: Int, newVersion: Int) = this@CatalogDb.onUpgrade(db, oldVersion, newVersion)
    }

    // Opened with write-ahead logging, so the screens keep reading while a guide refresh writes.
    private val connection = files.open(name, schema)
    private val readableDatabase: SqlDatabase get() = connection.readable
    private val writableDatabase: SqlDatabase get() = connection.writable

    fun close() = connection.close()

    private fun onConfigure(db: SqlDatabase) {
        db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
    }

    private fun onCreate(db: SqlDatabase) {
        createTables(db, "")
        db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
        createGuideTables(db)
        createProgressTable(db)
    }

    private fun onUpgrade(db: SqlDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createGuideTables(db)
        if (oldVersion < 3) createProgressTable(db)
        // Provider parent links for nested categories; filled on the next reload.
        if (oldVersion < 4) db.execSQL("ALTER TABLE categories ADD COLUMN parent TEXT")
        // When the provider added each film or series, for newest first; filled on the next reload.
        if (oldVersion < 5) db.execSQL("ALTER TABLE items ADD COLUMN added INTEGER")
        // Newest first without sorting every film each time Home or a list opens.
        if (oldVersion < 6) createIndexes(db)
        // Catch-up: a channel's archive days and a playlist's catch-up rule; filled on the next reload.
        if (oldVersion < 7) {
            db.execSQL("ALTER TABLE items ADD COLUMN archive INTEGER")
            db.execSQL("ALTER TABLE items ADD COLUMN catchup TEXT")
        }
        // Portals: each category's own count, the next page to ask for, and the adults mark.
        if (oldVersion < 8) {
            db.execSQL("ALTER TABLE categories ADD COLUMN total INTEGER")
            db.execSQL("ALTER TABLE categories ADD COLUMN next_page INTEGER")
            db.execSQL("ALTER TABLE categories ADD COLUMN adult INTEGER")
        }
    }

    // ---- Movies and series ----

    /** Groups of [kind] in the provider's order, with item counts; empty groups left out. */
    fun groups(kind: ContentKind): List<LiveGroup> {
        val out = ArrayList<LiveGroup>()
        readableDatabase.rawQuery(
            "SELECT c.id, c.name, COUNT(i.id) FROM categories c JOIN items i ON i.kind = c.kind AND i.category_id = c.id " +
                "WHERE c.kind = ? GROUP BY c.id, c.name ORDER BY MAX(IFNULL(c.adult, 0)), MIN(c.ord)",
            arrayOf(kind.ordinal.toString()),
        ).use { c -> while (c.moveToNext()) out += LiveGroup(c.getString(0), c.getString(1), c.getInt(2)) }
        return out
    }

    fun count(kind: ContentKind): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM items WHERE kind = ?", arrayOf(kind.ordinal.toString()),
    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** Movies or series of one group (or all), newest first, at most [limit] (and never more than [MAX_LIST]). */
    fun vodItems(kind: ContentKind, groupId: String?, limit: Int = MAX_LIST): List<VodItem> {
        val args = mutableListOf(kind.ordinal.toString())
        val where = if (groupId != null) { args += groupId; "kind = ? AND category_id = ?" } else "kind = ?"
        return vodWhere(where, args.toTypedArray(), limit.coerceIn(1, MAX_LIST))
    }

    fun vodItem(kind: ContentKind, id: String): VodItem? =
        vodWhere("kind = ? AND id = ?", arrayOf(kind.ordinal.toString(), id), 1).firstOrNull()

    /** [where] is always a constant from this file; values only ever go in [args]. */
    private fun vodWhere(where: String, args: Array<String>, limit: Int): List<VodItem> {
        val out = ArrayList<VodItem>()
        readableDatabase.rawQuery(
            "SELECT kind, id, name, image, category_id, stream_mode, stream_id, stream_ext, stream_url, year, rating, added FROM items " +
                "WHERE $where ORDER BY added DESC, rowid LIMIT $limit",
            args,
        ).use { c ->
            while (c.moveToNext()) {
                val kind = ContentKind.entries.getOrNull(c.getInt(0)) ?: continue
                val locator = when (c.getInt(5)) {
                    1 -> StreamLocator.Xtream(kind, c.getString(6), c.getStringOrNull(7))
                    2 -> (ProviderUrl.parse(c.getString(8)) as? UrlCheck.Valid)?.url?.let { StreamLocator.Direct(it) } ?: continue
                    // A portal film's own id, for its files when its command alone doesn't play.
                    3 -> StreamLocator.Stalker(kind, c.getString(8), movieId = c.getString(1).takeIf { kind == ContentKind.MOVIE })
                    else -> null
                }
                out += VodItem(kind, c.getString(1), c.getString(2), c.getStringOrNull(3), c.getStringOrNull(4), locator, c.getStringOrNull(9), c.getStringOrNull(10), if (c.isNull(11)) null else c.getLong(11))
            }
        }
        return out
    }

    // ---- Nested categories ----

    /** Every category of [kind] in the provider's order, with its parent and own item count (empty ones too). */
    fun categoryRows(kind: ContentKind): List<CategoryTree.Row> {
        val out = ArrayList<CategoryTree.Row>()
        readableDatabase.rawQuery(
            "SELECT c.id, c.name, c.parent, MAX(COUNT(i.id), IFNULL(MAX(c.total), 0)), MAX(c.next_page = 1 AND c.total IS NULL) FROM categories c LEFT JOIN items i ON i.kind = c.kind AND i.category_id = c.id " +
                "WHERE c.kind = ? GROUP BY c.id ORDER BY MAX(IFNULL(c.adult, 0)), MIN(c.ord)",
            arrayOf(kind.ordinal.toString()),
        ).use { c -> while (c.moveToNext()) out += CategoryTree.Row(c.getString(0), c.getString(1), c.getStringOrNull(2), c.getInt(3), keep = !c.isNull(4) && c.getInt(4) == 1) }
        return out
    }

    /** Provider parent links of [kind], child id → parent id (only categories that have one). */
    fun parentLinks(kind: ContentKind): Map<String, String> {
        val out = HashMap<String, String>()
        readableDatabase.rawQuery(
            "SELECT id, parent FROM categories WHERE kind = ? AND parent IS NOT NULL",
            arrayOf(kind.ordinal.toString()),
        ).use { c -> while (c.moveToNext()) out[c.getString(0)] = c.getString(1) }
        return out
    }

    /** Channels in any of [groupIds] (a category and those below it), in the usual order. */
    fun liveChannelsIn(groupIds: Collection<String>): List<LiveChannel> =
        if (groupIds.size <= CHUNK) {
            liveChannelsWhere(
                "kind = ? AND category_id IN (${placeholders(groupIds.size)})",
                (listOf(ContentKind.LIVE.ordinal.toString()) + groupIds).toTypedArray(), MAX_LIST,
            )
        } else {
            // More categories than one query can name: read all, keep those inside, order unchanged.
            liveChannels(null).filter { it.groupId in groupIds }
        }

    /** Movies or series in any of [groupIds], newest first, at most [limit]. */
    fun vodItemsIn(kind: ContentKind, groupIds: Collection<String>, limit: Int = MAX_LIST): List<VodItem> =
        if (groupIds.size <= CHUNK) {
            vodWhere(
                "kind = ? AND category_id IN (${placeholders(groupIds.size)})",
                (listOf(kind.ordinal.toString()) + groupIds).toTypedArray(), limit.coerceIn(1, MAX_LIST),
            )
        } else {
            vodItems(kind, null).filter { it.groupId in groupIds }.take(limit)
        }

    // ---- Resume points ----

    fun saveProgress(p: WatchProgress) {
        writableDatabase.compileStatement(
            "INSERT OR REPLACE INTO progress (key, kind, item_id, episode_id, title, image, position_ms, duration_ms, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
        ).use {
            it.bindString(1, p.key)
            it.bindLong(2, p.kind.ordinal.toLong())
            it.bindString(3, p.itemId)
            p.episodeId?.let { e -> it.bindString(4, e) }
            it.bindString(5, p.title)
            p.image?.let { i -> it.bindString(6, i) }
            it.bindLong(7, p.positionMs)
            it.bindLong(8, p.durationMs)
            it.bindLong(9, p.updatedAt)
            it.executeInsert()
        }
        // Keep only the most recent entries.
        writableDatabase.execSQL("DELETE FROM progress WHERE key NOT IN (SELECT key FROM progress ORDER BY updated_at DESC LIMIT $MAX_PROGRESS)")
    }

    fun removeProgress(key: String) {
        writableDatabase.delete("progress", "key = ?", arrayOf(key))
    }

    /** Takes a film, or every episode of a series, out of Continue Watching. */
    fun removeItemProgress(kind: ContentKind, itemId: String) {
        writableDatabase.delete("progress", "kind = ? AND item_id = ?", arrayOf(kind.ordinal.toString(), itemId))
    }

    fun progress(key: String): WatchProgress? = progressWhere("key = ?", arrayOf(key)).firstOrNull()

    /** Resume points for one series' episodes, keyed by episode id. */
    fun seriesProgress(seriesId: String): Map<String, WatchProgress> =
        progressWhere("kind = ? AND item_id = ?", arrayOf(ContentKind.SERIES.ordinal.toString(), seriesId))
            .filter { it.episodeId != null }.associateBy { it.episodeId!! }

    /** Unfinished movies, or the latest episode per series, newest first. */
    fun continueWatching(kind: ContentKind): List<WatchProgress> =
        progressWhere("kind = ?", arrayOf(kind.ordinal.toString())).distinctBy { it.itemId }

    private fun progressWhere(where: String, args: Array<String>): List<WatchProgress> {
        val out = ArrayList<WatchProgress>()
        readableDatabase.rawQuery(
            "SELECT key, kind, item_id, episode_id, title, image, position_ms, duration_ms, updated_at FROM progress " +
                "WHERE $where ORDER BY updated_at DESC LIMIT $MAX_PROGRESS",
            args,
        ).use { c ->
            while (c.moveToNext()) {
                val kind = ContentKind.entries.getOrNull(c.getInt(1)) ?: continue
                out += WatchProgress(c.getString(0), kind, c.getString(2), c.getStringOrNull(3), c.getString(4), c.getStringOrNull(5), c.getLong(6), c.getLong(7), c.getLong(8))
            }
        }
        return out
    }

    /** Starts a reload. Call it, the parsers and [Writer.commit] on one background thread. */
    fun beginReplace(): Writer = Writer(writableDatabase)

    /** The Xtream server's time zone (for catch-up times), if it gave one. */
    fun serverTimeZone(): String? = readableDatabase.rawQuery("SELECT value FROM meta WHERE key = ?", arrayOf("server_tz")).use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }

    fun summary(): SavedSummary? {
        val db = readableDatabase
        val meta = HashMap<String, String>()
        db.rawQuery("SELECT key, value FROM meta", null).use { c -> while (c.moveToNext()) meta[c.getString(0)] = c.getString(1) }
        val loadedAt = meta["loaded_at"]?.toLongOrNull() ?: return null
        val counts = IntArray(ContentKind.entries.size)
        db.rawQuery("SELECT kind, COUNT(*) FROM items GROUP BY kind", null).use { c ->
            while (c.moveToNext()) c.getInt(0).takeIf { it in counts.indices }?.let { counts[it] = c.getInt(1) }
        }
        // A portal's titles come a page at a time: its own counts (or just having categories) say what it has.
        db.rawQuery("SELECT kind, SUM(IFNULL(total, 0)), COUNT(*) FROM categories WHERE next_page IS NOT NULL GROUP BY kind", null).use { c ->
            while (c.moveToNext()) c.getInt(0).takeIf { it in counts.indices }?.let { k -> counts[k] = maxOf(counts[k], c.getInt(1), if (c.getInt(2) > 0) 1 else 0) }
        }
        return SavedSummary(
            source = meta["source"].orEmpty(),
            loadedAt = loadedAt,
            live = counts[ContentKind.LIVE.ordinal],
            movies = counts[ContentKind.MOVIE.ordinal],
            series = counts[ContentKind.SERIES.ordinal],
            skipped = meta["skipped"]?.toIntOrNull() ?: 0,
            expiresAt = meta["expires_at"]?.toLongOrNull(),
            insecure = meta["insecure"] == "1",
            guide = guideStatus(),
            sections = meta["sections"]?.split(',')?.filter { it.isNotEmpty() },
            maxConnections = meta["max_connections"]?.toIntOrNull()?.takeIf { it in 1..100 },
        )
    }

    /**
     * A portal's sections and how much each holds so far: TV and radio are counted in full at load;
     * Video Club and Series grow as their categories are opened, so [PortalCounts.videoClubMore] and
     * [PortalCounts.seriesMore] say when more is still to come.
     */
    fun portalCounts(radioGroup: String): PortalCounts {
        val db = readableDatabase
        fun count(sql: String, vararg args: String): Int = db.rawQuery(sql, arrayOf(*args)).use { c -> if (c.moveToNext()) c.getInt(0) else 0 }
        val live = ContentKind.LIVE.ordinal.toString()
        val radio = count("SELECT COUNT(*) FROM items WHERE kind = ? AND category_id = ?", live, radioGroup)
        val tv = count("SELECT COUNT(*) FROM items WHERE kind = ?", live) - radio
        fun titles(kind: ContentKind): Int {
            val k = kind.ordinal.toString()
            return maxOf(count("SELECT COUNT(*) FROM items WHERE kind = ?", k), count("SELECT IFNULL(SUM(total), 0) FROM categories WHERE kind = ?", k))
        }
        fun more(kind: ContentKind) = count("SELECT COUNT(*) FROM categories WHERE kind = ? AND next_page IS NOT NULL AND next_page != 0", kind.ordinal.toString()) > 0
        return PortalCounts(tv, radio, titles(ContentKind.MOVIE), more(ContentKind.MOVIE), titles(ContentKind.SERIES), more(ContentKind.SERIES))
    }

    /** Live groups in the provider's order, with how many channels each holds. Empty groups are left out. */
    fun liveGroups(): List<LiveGroup> {
        val out = ArrayList<LiveGroup>()
        readableDatabase.rawQuery(
            "SELECT c.id, c.name, COUNT(i.id) FROM categories c JOIN items i ON i.kind = c.kind AND i.category_id = c.id " +
                "WHERE c.kind = ? GROUP BY c.id, c.name ORDER BY MAX(IFNULL(c.adult, 0)), MIN(c.ord)",
            arrayOf(ContentKind.LIVE.ordinal.toString()),
        ).use { c -> while (c.moveToNext()) out += LiveGroup(c.getString(0), c.getString(1), c.getInt(2)) }
        return out
    }

    /** True when some live channel keeps an archive (catch-up or a portal's TV Archive). */
    fun hasArchive(): Boolean = readableDatabase.rawQuery(
        "SELECT 1 FROM items WHERE kind = ? AND archive > 0 LIMIT 1", arrayOf(ContentKind.LIVE.ordinal.toString()),
    ).use { c -> c.moveToFirst() }

    fun liveCount(): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM items WHERE kind = ?", arrayOf(ContentKind.LIVE.ordinal.toString()),
    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** Channels of one group (or all when [groupId] is null), numbered ones first, at most [MAX_LIST]. */
    fun liveChannels(groupId: String?): List<LiveChannel> {
        val args = mutableListOf(ContentKind.LIVE.ordinal.toString())
        val where = if (groupId != null) { args += groupId; "kind = ? AND category_id = ?" } else "kind = ?"
        return liveChannelsWhere(where, args.toTypedArray(), MAX_LIST)
    }

    /** [where] is always a constant from this file; values only ever go in [args]. */
    private fun liveChannelsWhere(where: String, args: Array<String>, limit: Int): List<LiveChannel> {
        val out = ArrayList<LiveChannel>()
        readableDatabase.rawQuery(
            "SELECT id, num, name, image, category_id, stream_mode, stream_id, stream_ext, stream_url, archive, catchup FROM items " +
                "WHERE $where ORDER BY num IS NULL, num, rowid LIMIT $limit",
            args,
        ).use { c ->
            while (c.moveToNext()) {
                val locator = when (c.getInt(5)) {
                    1 -> StreamLocator.Xtream(ContentKind.LIVE, c.getString(6), c.getStringOrNull(7))
                    2 -> (ProviderUrl.parse(c.getString(8)) as? UrlCheck.Valid)?.url?.let { StreamLocator.Direct(it) }
                    3 -> StreamLocator.Stalker(ContentKind.LIVE, c.getString(8))
                    else -> null
                } ?: continue
                out += LiveChannel(
                    id = c.getString(0),
                    number = if (c.isNull(1)) null else c.getInt(1),
                    name = c.getString(2),
                    image = c.getStringOrNull(3),
                    groupId = c.getStringOrNull(4),
                    locator = locator,
                    archiveDays = if (c.isNull(9)) 0 else c.getInt(9).coerceIn(0, CatchUp.MAX_DAYS),
                    catchUp = c.getStringOrNull(10),
                )
            }
        }
        return out
    }

    private fun SqlCursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)

    fun clear() {
        writableDatabase.transaction {
            delete("items", null, null)
            delete("categories", null, null)
            delete("meta", null, null)
            delete("guide_names", null, null)
            delete("programmes", null, null)
            delete("guide_map", null, null)
            delete("reminders", null, null)
            delete("progress", null, null)
        }
    }

    // ---- TV guide ----

    /** Starts replacing the guide. Same threading rules as [beginReplace]. */
    fun beginGuide(): GuideWriter = GuideWriter(writableDatabase)

    fun guideStatus(): GuideStatus? {
        val meta = HashMap<String, String>()
        readableDatabase.rawQuery("SELECT key, value FROM meta WHERE key LIKE 'guide%'", null).use { c ->
            while (c.moveToNext()) meta[c.getString(0)] = c.getString(1)
        }
        if (meta.isEmpty()) return null
        return GuideStatus(
            loadedAt = meta["guide_loaded_at"]?.toLongOrNull(),
            programmes = meta["guide_programmes"]?.toIntOrNull() ?: 0,
            matchedChannels = meta["guide_matched"]?.toIntOrNull() ?: 0,
            lastError = meta["guide_error"],
            lastAttempt = meta["guide_attempt"]?.toLongOrNull(),
        )
    }

    fun recordGuideFailure(error: String) {
        writableDatabase.transaction {
            putMeta(this, "guide_error", error)
            putMeta(this, "guide_attempt", System.currentTimeMillis().toString())
        }
    }

    /** The programme on now and the next one for a channel. [now] is Unix seconds. */
    fun nowAndNext(itemId: String, now: Long): List<GuideEntry> {
        val out = ArrayList<GuideEntry>(2)
        readableDatabase.rawQuery(
            "SELECT p.start, p.stop, p.title, p.description FROM guide_map m JOIN programmes p ON p.channel = m.channel " +
                "WHERE m.item_id = ? AND p.stop > ? ORDER BY p.start LIMIT 2",
            arrayOf(itemId, now.toString()),
        ).use { c -> while (c.moveToNext()) out += c.entry() }
        return out
    }

    /** What's on now, for many channels at once (keyed by item id). */
    fun nowPlaying(itemIds: List<String>, now: Long): Map<String, GuideEntry> {
        val out = HashMap<String, GuideEntry>()
        // A long list (e.g. 30,000 channels) is answered with one query over every channel that
        // has guide data, rather than dozens of batches; the list then picks out its own.
        if (itemIds.size > CHUNK) {
            val wanted = itemIds.toHashSet()
            readableDatabase.rawQuery(
                "SELECT m.item_id, p.start, p.stop, p.title, p.description FROM guide_map m JOIN programmes p ON p.channel = m.channel " +
                    "WHERE p.start <= ? AND p.stop > ?",
                arrayOf(now.toString(), now.toString()),
            ).use { c -> while (c.moveToNext()) c.getString(0).takeIf { it in wanted }?.let { out[it] = c.entry(1) } }
            return out
        }
        for (chunk in itemIds.chunked(CHUNK)) {
            readableDatabase.rawQuery(
                "SELECT m.item_id, p.start, p.stop, p.title, p.description FROM guide_map m JOIN programmes p ON p.channel = m.channel " +
                    "WHERE m.item_id IN (${placeholders(chunk.size)}) AND p.start <= ? AND p.stop > ?",
                (chunk + now.toString() + now.toString()).toTypedArray(),
            ).use { c -> while (c.moveToNext()) out[c.getString(0)] = c.entry(1) }
        }
        return out
    }

    /** Programmes overlapping [from]..[until] for the given channels, in time order. */
    fun programmes(itemIds: List<String>, from: Long, until: Long): Map<String, List<GuideEntry>> {
        val out = HashMap<String, MutableList<GuideEntry>>()
        for (chunk in itemIds.chunked(CHUNK)) {
            readableDatabase.rawQuery(
                "SELECT m.item_id, p.start, p.stop, p.title, p.description FROM guide_map m JOIN programmes p ON p.channel = m.channel " +
                    "WHERE m.item_id IN (${placeholders(chunk.size)}) AND p.stop > ? AND p.start < ? ORDER BY p.start",
                (chunk + from.toString() + until.toString()).toTypedArray(),
            ).use { c -> while (c.moveToNext()) out.getOrPut(c.getString(0)) { ArrayList() } += c.entry(1) }
        }
        return out
    }

    // ---- Search ----

    /** Names containing [q], those starting with it first. [q] is a bound value, with LIKE's wildcards escaped. */
    fun searchLive(q: String): List<LiveChannel> {
        val (contains, starts) = likePatterns(q)
        return liveChannelsWhere("kind = ? AND name LIKE ? ESCAPE '\\'", arrayOf(ContentKind.LIVE.ordinal.toString(), contains), SEARCH_SCAN)
            .sortedBy { !it.name.startsWith(starts.dropLast(1), ignoreCase = true) }
    }

    fun searchVod(kind: ContentKind, q: String): List<VodItem> {
        val (contains, starts) = likePatterns(q)
        return vodWhere("kind = ? AND name LIKE ? ESCAPE '\\'", arrayOf(kind.ordinal.toString(), contains), SEARCH_SCAN)
            .sortedBy { !it.name.startsWith(starts.dropLast(1), ignoreCase = true) }
    }

    private fun likePatterns(q: String): Pair<String, String> {
        val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return "%$escaped%" to "$q%"
    }

    /** Live channels by id (favourites, recently watched), in the order given; missing ones are skipped. */
    fun liveChannelsByIds(ids: List<String>): List<LiveChannel> {
        val found = HashMap<String, LiveChannel>()
        for (chunk in ids.chunked(CHUNK)) {
            liveChannelsWhere(
                "kind = ? AND id IN (${placeholders(chunk.size)})",
                (listOf(ContentKind.LIVE.ordinal.toString()) + chunk).toTypedArray(),
                chunk.size,
            ).forEach { found[it.id] = it }
        }
        return ids.mapNotNull(found::get)
    }

    /** One live channel by id, e.g. for a reminder. */
    fun liveChannel(id: String): LiveChannel? = liveChannelsWhere("kind = ? AND id = ?", arrayOf(ContentKind.LIVE.ordinal.toString(), id), 1).firstOrNull()

    // ---- Reminders ----

    fun addReminder(r: Reminder) {
        writableDatabase.compileStatement(
            "INSERT OR REPLACE INTO reminders (item_id, start, stop, title, channel_name) VALUES (?, ?, ?, ?, ?)",
        ).use {
            it.bindString(1, r.itemId)
            it.bindLong(2, r.start)
            it.bindLong(3, r.stop)
            it.bindString(4, r.title)
            it.bindString(5, r.channelName)
            it.executeInsert()
        }
    }

    fun removeReminder(itemId: String, start: Long) {
        writableDatabase.delete("reminders", "item_id = ? AND start = ?", arrayOf(itemId, start.toString()))
    }

    fun reminders(): List<Reminder> {
        val out = ArrayList<Reminder>()
        readableDatabase.rawQuery("SELECT item_id, start, stop, title, channel_name FROM reminders ORDER BY start LIMIT $MAX_REMINDERS", null).use { c ->
            while (c.moveToNext()) out += Reminder(c.getString(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4))
        }
        return out
    }

    /** Drops reminders for programmes that have already finished. */
    fun pruneReminders(now: Long) {
        writableDatabase.delete("reminders", "stop <= ?", arrayOf(now.toString()))
    }

    private fun SqlCursor.entry(from: Int = 0) =
        GuideEntry(getLong(from), getLong(from + 1), getString(from + 2), getStringOrNull(from + 3))

    /** Like [Writer]: new tables filled in short transactions, swapped in at [commit]. */
    inner class GuideWriter internal constructor(private val db: SqlDatabase) : GuideSink {
        private val insertName: SqlStatement
        private val insertProgramme: SqlStatement
        private var open = true
        private val batch = Batch(db)

        init {
            db.transaction {
                db.execSQL("DROP TABLE IF EXISTS guide_names_new")
                db.execSQL("DROP TABLE IF EXISTS programmes_new")
                createGuideData(db, "_new")
            }
            insertName = db.compileStatement("INSERT OR IGNORE INTO guide_names_new (id, name_key) VALUES (?, ?)")
            insertProgramme = db.compileStatement(
                "INSERT OR IGNORE INTO programmes_new (channel, start, stop, title, description) VALUES (?, ?, ?, ?, ?)",
            )
        }

        override fun channelName(id: String, name: String) {
            val key = nameKey(name) ?: return
            batch.add { writeName(id, key) }
        }

        private fun writeName(id: String, key: String) {
            insertName.clearBindings()
            insertName.bindString(1, id)
            insertName.bindString(2, key)
            insertName.executeInsert()
        }

        override fun programme(programme: Programme) = batch.add { write(programme) }

        private fun write(programme: Programme) {
            val s = insertProgramme
            s.clearBindings()
            s.bindString(1, programme.channel)
            s.bindLong(2, programme.start)
            s.bindLong(3, programme.stop)
            s.bindString(4, programme.title)
            programme.description?.let { s.bindString(5, it) }
            s.executeInsert()
        }

        fun commit(summary: GuideSummary) {
            check(open)
            batch.flush()
            db.beginTransaction()
            db.execSQL("DROP TABLE guide_names")
            db.execSQL("DROP TABLE programmes")
            db.execSQL("ALTER TABLE guide_names_new RENAME TO guide_names")
            db.execSQL("ALTER TABLE programmes_new RENAME TO programmes")
            val matched = rebuildGuideMap(db)
            db.delete("meta", "key LIKE 'guide%'", null)
            putMeta(db, "guide_loaded_at", System.currentTimeMillis().toString())
            putMeta(db, "guide_attempt", System.currentTimeMillis().toString())
            putMeta(db, "guide_programmes", summary.programmes.toString())
            putMeta(db, "guide_matched", matched.toString())
            db.setTransactionSuccessful()
            finish()
        }

        fun abort() {
            if (!open) return
            open = false
            insertName.close()
            insertProgramme.close()
            batch.clear()
            runCatching { db.transaction { db.execSQL("DROP TABLE IF EXISTS guide_names_new"); db.execSQL("DROP TABLE IF EXISTS programmes_new") } }
        }

        private fun finish() {
            open = false
            insertName.close()
            insertProgramme.close()
            db.endTransaction()
        }
    }

    /**
     * A writer's rows, kept in memory and written [SIZE] at a time, each lot in one short transaction:
     * fast, and no transaction stays open while the download waits on the network, so other writes
     * (watch progress, reminders, the guide) never wait for a load. Used by one thread, like the writer.
     */
    private class Batch(private val db: SqlDatabase) {
        private val pending = ArrayList<() -> Unit>()

        fun add(write: () -> Unit) {
            pending += write
            if (pending.size >= SIZE) flush()
        }

        /** Writes what's waiting, in one transaction. */
        fun flush() {
            if (pending.isEmpty()) return
            db.transaction { pending.forEach { it() } }
            pending.clear()
        }

        fun clear() = pending.clear()

        companion object {
            const val SIZE = 2000
        }
    }


    /** Binds [item] to an INSERT into items with the columns in [ITEM_COLUMNS] order, and runs it. */
    private fun bindItem(s: SqlStatement, item: CatalogItem) {
        run {
            s.clearBindings()
            s.bindLong(1, item.kind.ordinal.toLong())
            s.bindString(2, item.id)
            s.bindString(3, item.name)
            item.number?.let { s.bindLong(4, it.toLong()) }
            item.image?.let { s.bindString(5, it) }
            item.categoryId?.let { s.bindString(6, it) }
            item.epgId?.let { s.bindString(7, it) }
            when (val st = item.stream) {
                null -> s.bindLong(8, 0)
                is StreamLocator.Xtream -> {
                    s.bindLong(8, 1)
                    s.bindString(9, st.streamId)
                    st.extension?.let { s.bindString(10, it) }
                }
                is StreamLocator.Direct -> {
                    s.bindLong(8, 2)
                    s.bindString(11, st.url.full())
                }
                // A portal's play command (the MAC already taken out), turned into an address at play time.
                is StreamLocator.Stalker -> {
                    s.bindLong(8, 3)
                    s.bindString(11, st.cmd)
                }
                // Made at play time from the guide; never part of a catalogue.
                is StreamLocator.CatchUp, is StreamLocator.Recorded -> s.bindLong(8, 0)
            }
            item.year?.let { s.bindString(12, it) }
            item.rating?.let { s.bindString(13, it) }
            item.added?.let { s.bindLong(14, it) }
            if (item.archiveDays > 0) s.bindLong(15, item.archiveDays.toLong())
            item.catchUp?.let { s.bindString(16, it) }
            s.executeInsert()
        }
    }

    // ---- A portal's films and series, a page at a time ----

    /** Where a portal category's pages have got to: the next page to ask for (0 once all are in) and its count. */
    class Paging(val next: Int, val total: Int?)

    /** [kind]/[id]'s paging; a category never asked for starts at page 1. */
    fun paging(kind: ContentKind, id: String): Paging? =
        readableDatabase.rawQuery("SELECT next_page, total FROM categories WHERE kind = ? AND id = ?", arrayOf(kind.ordinal.toString(), id)).use { c ->
            if (!c.moveToFirst()) null else Paging(if (c.isNull(0)) 1 else c.getInt(0), if (c.isNull(1)) null else c.getInt(1))
        }

    /** Paging of the portal's "All" list for [kind] (kept with the catalogue's other notes). */
    fun allPaging(kind: ContentKind): Int = readableDatabase.rawQuery("SELECT value FROM meta WHERE key = ?", arrayOf("all_next_${kind.ordinal}")).use { c ->
        if (c.moveToFirst()) c.getString(0).toIntOrNull() ?: 1 else 1
    }

    /**
     * Adds a page of a portal category's titles. [source] is the category paged ([ALL_ID] for
     * "All"); [next] is the page after this one, or 0 when there are no more. A series met in a films
     * category gets a Series category of the same name, so it shows under Series too.
     */
    fun addPage(sourceKind: ContentKind, source: String, items: List<CatalogItem>, total: Int, next: Int) {
        val db = writableDatabase
        db.transaction {
            val insert = db.compileStatement("INSERT OR IGNORE INTO items (" + ITEM_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
            try { items.forEach { bindItem(insert, it) } } finally { insert.close() }
            for (cat in items.filter { it.kind == ContentKind.SERIES }.mapNotNull { it.categoryId }.toSet()) {
                bound(db, "INSERT OR IGNORE INTO categories (kind, id, name, ord, adult) SELECT ?, id, name, ord, adult FROM categories WHERE kind = ? AND id = ?",
                    ContentKind.SERIES.ordinal.toString(), ContentKind.MOVIE.ordinal.toString(), cat)
            }
            if (source == ALL_ID) putMeta(db, "all_next_${sourceKind.ordinal}", next.toString())
            else bound(db, "UPDATE categories SET total = ?, next_page = ? WHERE kind = ? AND id = ?", total.toString(), next.toString(), sourceKind.ordinal.toString(), source)
        }
    }

    /** Runs [sql] with [args] bound in order (values never go into the SQL text). */
    private fun bound(db: SqlDatabase, sql: String, vararg args: String) {
        val st = db.compileStatement(sql)
        try {
            args.forEachIndexed { i, a -> st.bindString(i + 1, a) }
            st.executeInsert()
        } finally {
            st.close()
        }
    }

    /** After a portal's load: every film and series category starts at page 1, so it's listed before its titles are asked for. */
    fun markPortalCategories() = writableDatabase.execSQL(
        "UPDATE categories SET next_page = 1 WHERE kind IN (${ContentKind.MOVIE.ordinal}, ${ContentKind.SERIES.ordinal}) AND next_page IS NULL",
    )

    /** Group keys (AppSettings.groupKey) of every category the provider marked for adults. */
    fun adultKeys(): Set<String> = readableDatabase.rawQuery("SELECT kind, id FROM categories WHERE adult = 1", null).use { c ->
        HashSet<String>().apply { while (c.moveToNext()) add("${c.getInt(0)}:${c.getString(1)}") }
    }


    /**
     * Fills new tables beside the current ones and swaps them in at [commit]. Rows go in in short
     * transactions ([Batch]), never one held for the whole download: the database's write lock stays
     * free in between, so other writes (watch progress, reminders, the guide) never wait for minutes.
     */
    inner class Writer internal constructor(private val db: SqlDatabase) : CatalogSink {
        private val insertCategory: SqlStatement
        private val insertItem: SqlStatement
        private var open = true
        private val batch = Batch(db)

        init {
            db.transaction {
                db.execSQL("DROP TABLE IF EXISTS items_new")
                db.execSQL("DROP TABLE IF EXISTS categories_new")
                createTables(db, "_new")
            }
            insertCategory = db.compileStatement("INSERT OR IGNORE INTO categories_new (kind, id, name, ord, parent, adult) VALUES (?, ?, ?, ?, ?, ?)")
            insertItem = db.compileStatement("INSERT OR IGNORE INTO items_new (" + ITEM_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
        }

        override fun category(category: Category) = batch.add { write(category) }

        private fun write(category: Category) {
            insertCategory.clearBindings()
            insertCategory.bindLong(1, category.kind.ordinal.toLong())
            insertCategory.bindString(2, category.id)
            insertCategory.bindString(3, category.name)
            insertCategory.bindLong(4, category.order.toLong())
            category.parentId?.let { insertCategory.bindString(5, it) }
            if (category.adult || dev.hew7.tv.core.provider.AdultCheck.looksAdult(category.name)) insertCategory.bindLong(6, 1)
            insertCategory.executeInsert()
        }

        override fun item(item: CatalogItem) = batch.add { write(item) }

        private fun write(item: CatalogItem) = bindItem(insertItem, item)

        /** Swaps the new catalog in. [source] is what the summary screen shows: never a full address. */
        fun commit(summary: LoadSummary, source: String, insecure: Boolean) {
            check(open)
            batch.flush()
            db.beginTransaction()
            db.execSQL("DROP TABLE items")
            db.execSQL("DROP TABLE categories")
            db.execSQL("ALTER TABLE items_new RENAME TO items")
            db.execSQL("ALTER TABLE categories_new RENAME TO categories")
            createIndexes(db)
            rebuildGuideMap(db)
            db.delete("meta", "key NOT LIKE 'guide%'", null)
            putMeta("source", source)
            putMeta("loaded_at", System.currentTimeMillis().toString())
            putMeta("skipped", summary.skipped.toString())
            putMeta("insecure", if (insecure) "1" else "0")
            summary.account?.expiresAt?.let { putMeta("expires_at", it.toString()) }
            summary.account?.sections?.let { putMeta("sections", it.joinToString(",")) }
            summary.account?.timezone?.let { putMeta("server_tz", it) }
            summary.account?.maxConnections?.let { putMeta("max_connections", it.toString()) }
            db.setTransactionSuccessful()
            finish()
        }

        /** Throws the partial reload away; the previous catalog stays as it was. */
        fun abort() {
            if (!open) return
            open = false
            insertCategory.close()
            insertItem.close()
            batch.clear()
            // The half-filled new tables go too (a later load would drop them anyway).
            runCatching { db.transaction { db.execSQL("DROP TABLE IF EXISTS items_new"); db.execSQL("DROP TABLE IF EXISTS categories_new") } }
        }

        private fun finish() {
            open = false
            insertCategory.close()
            insertItem.close()
            db.endTransaction()
        }

        private fun putMeta(key: String, value: String) = putMeta(db, key, value)
    }

    companion object {
        const val NAME = "catalog.db"
        const val VERSION = 8
        const val MAX_PROGRESS = 300
        const val SEARCH_SCAN = 300

        fun createProgressTable(db: SqlDatabase) {
            db.execSQL(
                "CREATE TABLE progress (key TEXT PRIMARY KEY, kind INTEGER NOT NULL, item_id TEXT NOT NULL, episode_id TEXT, " +
                    "title TEXT NOT NULL, image TEXT, position_ms INTEGER NOT NULL, duration_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL)",
            )
        }
        const val MAX_LIST = 50_000

        fun createTables(db: SqlDatabase, suffix: String) {
            db.execSQL(
                "CREATE TABLE categories$suffix (kind INTEGER NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL, " +
                    "ord INTEGER NOT NULL, parent TEXT, total INTEGER, next_page INTEGER, adult INTEGER, PRIMARY KEY (kind, id))",
            )
            db.execSQL(
                "CREATE TABLE items$suffix (kind INTEGER NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL, num INTEGER, " +
                    "image TEXT, category_id TEXT, epg_id TEXT, stream_mode INTEGER NOT NULL, stream_id TEXT, " +
                    "stream_ext TEXT, stream_url TEXT, year TEXT, rating TEXT, added INTEGER, archive INTEGER, catchup TEXT, PRIMARY KEY (kind, id))",
            )
        }

        fun createIndexes(db: SqlDatabase) {
            db.execSQL("CREATE INDEX IF NOT EXISTS items_by_category ON items (kind, category_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS items_by_number ON items (kind, num)")
            // SQLite sorts missing dates last when newest come first, so this one index serves "newest first".
            db.execSQL("CREATE INDEX IF NOT EXISTS items_by_added ON items (kind, added)")
        }

        const val CHUNK = 400 // bound parameters per query, well under SQLite's limit
        const val ITEM_COLUMNS = "kind, id, name, num, image, category_id, epg_id, stream_mode, stream_id, stream_ext, stream_url, year, rating, added, archive, catchup"
        /** A portal's own "everything" category, paged like the others. */
        const val ALL_ID = "*"
        /** Titles found by a portal search: kept so they open and resume like others; no category is paged by it. */
        const val SEARCH_ID = "?search"
        const val MAX_REMINDERS = 500

        fun createGuideTables(db: SqlDatabase) {
            createGuideData(db, "")
            db.execSQL("CREATE TABLE guide_map (item_id TEXT PRIMARY KEY, channel TEXT NOT NULL)")
            db.execSQL(
                "CREATE TABLE reminders (item_id TEXT NOT NULL, start INTEGER NOT NULL, stop INTEGER NOT NULL, " +
                    "title TEXT NOT NULL, channel_name TEXT NOT NULL, PRIMARY KEY (item_id, start))",
            )
        }

        fun createGuideData(db: SqlDatabase, suffix: String) {
            db.execSQL("CREATE TABLE guide_names$suffix (id TEXT NOT NULL, name_key TEXT NOT NULL, PRIMARY KEY (id, name_key))")
            db.execSQL(
                "CREATE TABLE programmes$suffix (channel TEXT NOT NULL, start INTEGER NOT NULL, stop INTEGER NOT NULL, " +
                    "title TEXT NOT NULL, description TEXT, PRIMARY KEY (channel, start)) WITHOUT ROWID",
            )
        }

        /**
         * Links each live channel to its guide channel: by its guide id when the guide knows it, else
         * by a loose match on the channel name. Returns how many channels were linked.
         */
        fun rebuildGuideMap(db: SqlDatabase): Int {
            val ids = HashSet<String>()
            val byName = HashMap<String, String>()
            db.rawQuery("SELECT id, name_key FROM guide_names ORDER BY rowid", null).use { c ->
                while (c.moveToNext()) {
                    ids += c.getString(0)
                    byName.putIfAbsent(c.getString(1), c.getString(0))
                }
            }
            db.delete("guide_map", null, null)
            if (ids.isEmpty()) return 0
            var matched = 0
            db.compileStatement("INSERT OR IGNORE INTO guide_map (item_id, channel) VALUES (?, ?)").use { insert ->
                db.rawQuery("SELECT id, epg_id, name FROM items WHERE kind = ?", arrayOf(ContentKind.LIVE.ordinal.toString())).use { c ->
                    while (c.moveToNext()) {
                        // A portal's own guide names its channels by id ("portal:123"); others by guide id, then name.
                        val byPortal = (dev.hew7.tv.core.provider.stalker.StalkerClient.PORTAL_GUIDE + c.getString(0)).takeIf { it in ids }
                        val byId = if (c.isNull(1)) null else guideKey(c.getString(1)).takeIf { it in ids }
                        val channel = byPortal ?: byId ?: nameKey(c.getString(2))?.let(byName::get) ?: continue
                        insert.clearBindings()
                        insert.bindString(1, c.getString(0))
                        insert.bindString(2, channel)
                        insert.executeInsert()
                        matched++
                    }
                }
            }
            return matched
        }

        fun putMeta(db: SqlDatabase, key: String, value: String) {
            db.compileStatement("INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)").use {
                it.bindString(1, key)
                it.bindString(2, value)
                it.executeInsert()
            }
        }

        fun placeholders(n: Int) = List(n) { "?" }.joinToString(",")
    }
}

data class GuideStatus(
    val loadedAt: Long?,
    val programmes: Int,
    /** Live channels that have guide data. */
    val matchedChannels: Int,
    /** Why the last guide download failed (a [dev.hew7.tv.core.provider.ProviderError] name), if it did. */
    val lastError: String?,
    val lastAttempt: Long?,
)

/** A programme as the screens see it. Times are Unix seconds. */
data class GuideEntry(val start: Long, val stop: Long, val title: String, val description: String?)

data class SearchResults(val channels: List<LiveChannel>, val movies: List<VodItem>, val series: List<VodItem>) {
    val isEmpty get() = channels.isEmpty() && movies.isEmpty() && series.isEmpty()
}

/** A movie or series as the screens see it. [locator] is null for an Xtream series (episodes load on open). */
data class VodItem(
    val kind: ContentKind,
    val id: String,
    val name: String,
    val image: String?,
    val groupId: String?,
    val locator: StreamLocator?,
    val year: String?,
    val rating: String?,
    /** When the provider added it (seconds since 1970), if it says. */
    val added: Long? = null,
)

/** Where the viewer stopped. Movies use key "m:<id>", episodes "e:<seriesId>:<episodeId>". */
data class WatchProgress(
    val key: String,
    val kind: ContentKind,
    val itemId: String,
    val episodeId: String?,
    val title: String,
    val image: String?,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
) {
    val fraction: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

data class Reminder(val itemId: String, val start: Long, val stop: Long, val title: String, val channelName: String)

data class SavedSummary(
    /** Server name only, e.g. "tv.example.com", never the full address. */
    val source: String,
    val loadedAt: Long,
    val live: Int,
    val movies: Int,
    val series: Int,
    val skipped: Int,
    val expiresAt: Long?,
    val insecure: Boolean,
    val guide: GuideStatus?,
    /** A portal's switched-on sections (see StalkerClient.SECTIONS); null when the provider doesn't say. */
    val sections: List<String>? = null,
    /** How many streams the provider's plan allows at once; null when it doesn't say. */
    val maxConnections: Int? = null,
)

/** A group of channels, movies or series. [locked] means the parental PIN is needed to open it. */
/**
 * A row in a group list. [hasChildren]: OK opens the level below. [isUp]: the "‹ name" row at the top of
 * an opened level, which shows everything in it and goes back up on OK.
 */
data class LiveGroup(
    val id: String,
    val name: String,
    val count: Int,
    val locked: Boolean = false,
    val hasChildren: Boolean = false,
    val isUp: Boolean = false,
)

/** A channel as the screens see it. [locator] says where to play it from; never show or log it. */
data class LiveChannel(
    val id: String,
    val number: Int?,
    val name: String,
    val image: String?,
    val groupId: String?,
    val locator: StreamLocator,
    /** Days of archive for catch-up (0: none). */
    val archiveDays: Int = 0,
    /** A playlist channel's catch-up rule, or null. */
    val catchUp: String? = null,
)

/** What a portal's sections hold so far; a "more" flag means its count still grows as categories open. */
class PortalCounts(val tv: Int, val radio: Int, val videoClub: Int, val videoClubMore: Boolean, val series: Int, val seriesMore: Boolean)
