package dev.hew7.tv.live

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.data.ChannelList
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.data.CategoryLevels
import dev.hew7.tv.data.GuideEntry
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.LiveGroup
import dev.hew7.tv.data.ProviderRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Given the repository rather than an Android Application, so it runs on every system.
class LiveViewModel(val repo: ProviderRepository) : ViewModel() {


    /** The category levels; the list shows one at a time. */
    val levels = CategoryLevels(ContentKind.LIVE, repo)

    /** Favourites, Recently watched and All channels, above the outermost level. */
    private var topRows: List<LiveGroup> = emptyList()

    /** Asks the screen to move focus to this row of [groups] (after opening or leaving a level). */
    var groupFocusRequest by mutableStateOf<Int?>(null)

    /** "All Channels" has a null id. */
    var groups by mutableStateOf<List<LiveGroup>>(emptyList())
        private set
    var selectedGroup by mutableStateOf<String?>(null)
        private set
    var channels by mutableStateOf<List<LiveChannel>>(emptyList())
        private set

    /** Every live channel, for the TV guide. */
    var allChannels by mutableStateOf<List<LiveChannel>>(emptyList())
        private set
    var focusedIndex by mutableIntStateOf(0)
    var loading by mutableStateOf(true)
        private set
    var numberEntry by mutableStateOf("")
        private set

    /** Asks the screen to move focus to this channel index (after a number jump or returning from the player). */
    var focusRequest by mutableStateOf<Int?>(null)

    /** What's on now for the channels in the list, by channel id. */
    var nowPlaying by mutableStateOf<Map<String, GuideEntry>>(emptyMap())
        private set

    /** Now and next for the focused channel. */
    var focusedGuide by mutableStateOf<List<GuideEntry>>(emptyList())
        private set

    /**
     * True while this list shows a portal's radio stations (the Radio section) rather than TV;
     * each leaves the other's stations out. Set before [reload].
     */
    var radio by mutableStateOf(false)

    private var groupJob: Job? = null
    private var numberJob: Job? = null
    private var guideJob: Job? = null

    init {
        reload()
        // Keeps "on now" current while the list is open.
        viewModelScope.launch {
            while (true) {
                delay(60_000)
                refreshGuide()
            }
        }
    }

    /** Re-reads guide data for what's on screen (also after a background guide refresh). */
    private suspend fun refreshGuide() {
        nowPlaying = repo.nowPlaying(channels)
        focusedGuide = channels.getOrNull(focusedIndex)?.let { repo.nowAndNext(it) }.orEmpty()
    }

    fun onFocusChannel(index: Int) {
        focusedIndex = index
        guideJob?.cancel()
        val channel = channels.getOrNull(index) ?: return
        guideJob = viewModelScope.launch {
            focusedGuide = repo.nowAndNext(channel)
        }
    }

    /**
     * Reads the channel list again, e.g. after the provider was reloaded or changed. With [keepPlace]
     * (the same provider's lists refreshed in the background) the opened categories, the group and
     * the channel in focus are put back as they were, if they're still there.
     */
    fun reload(keepPlace: Boolean = false) {
        groupJob?.cancel()
        val keepPath = if (keepPlace) levels.path.map { it.key } else emptyList()
        val keepGroup = if (keepPlace) selectedGroup else null
        val keepChannel = if (keepPlace) channels.getOrNull(focusedIndex)?.id else null
        loading = true
        selectedGroup = null
        focusedIndex = 0
        viewModelScope.launch {
            val radioGroup = dev.hew7.tv.core.provider.stalker.StalkerClient.RADIO_GROUP
            levels.reset(repo.categoryTree(ContentKind.LIVE).filter { (it.key == radioGroup) == radio })
            for (key in keepPath) if (!levels.open(key)) break
            allChannels = if (radio) repo.liveChannels(radioGroup) else repo.liveChannels(null).filter { it.groupId != radioGroup }
            topRows = if (radio) listOf(LiveGroup(ALL, tr("All Stations"), allChannels.size))
                else shortcutGroups() + LiveGroup(ALL, tr("All Channels"), allChannels.size)
            groups = levels.rows(topRows)
            val kept = keepGroup?.takeIf { !isLocked(it) }?.let { channelsOf(it) }?.takeIf { it.isNotEmpty() }
            selectedGroup = if (kept != null) keepGroup else null
            channels = kept ?: allChannels
            val at = keepChannel?.let { id -> channels.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: 0
            focusedIndex = at
            loading = false
            focusRequest = at
            refreshGuide()
            // A guide older than half a day is fetched again quietly; the list stays usable meanwhile.
            if (repo.refreshGuideIfOld()) refreshGuide()
        }
    }

    /**
     * Live TV set to [channel] (a shortcut from Home or Search): the categories above its group
     * opened, its group selected, the channel in focus, ready for Back from the player. Returns the
     * list it's in (its group, else all channels), or null when it isn't there (a hidden or locked group).
     */
    suspend fun showChannel(channel: LiveChannel): List<LiveChannel>? {
        groupJob?.cancel()
        loading = true
        val tree = repo.categoryTree(ContentKind.LIVE)
        levels.reset(tree)
        val target = channel.groupId?.let { levels.openTo(it) }?.takeIf { !isLocked(it) }
        val inGroup = target?.let { channelsOf(it) }?.takeIf { list -> list.any { it.id == channel.id } }
        if (inGroup == null) levels.reset(tree)
        topRows = shortcutGroups() + LiveGroup(ALL, tr("All Channels"), repo.liveCount())
        groups = levels.rows(topRows)
        allChannels = repo.liveChannels(null)
        selectedGroup = if (inGroup != null) target else null
        channels = inGroup ?: allChannels
        val at = channels.indexOfFirst { it.id == channel.id }
        focusedIndex = at.coerceAtLeast(0)
        loading = false
        focusRequest = focusedIndex
        refreshGuide()
        return channels.takeIf { at >= 0 }
    }

    /** Back from the player or guide: focus [channelId] in the list shown, wherever it now is. */
    fun returnTo(channelId: String?) {
        val at = channelId?.let { id -> channels.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: return
        focusedIndex = at
        focusRequest = at
    }

    /** Called when a group gets focus; waits briefly so scrolling past groups doesn't load each one. */
    fun showGroup(id: String?) {
        if (id == selectedGroup || isLocked(id)) return
        groupJob?.cancel()
        groupJob = viewModelScope.launch {
            delay(250)
            selectedGroup = id
            channels = channelsOf(id)
            focusedIndex = 0
            nowPlaying = repo.nowPlaying(channels)
        }
    }

    private suspend fun channelsOf(id: String?): List<LiveChannel> = when (id) {
        FAVOURITES -> repo.favouriteChannels()
        RECENT -> repo.recentChannels()
        else -> if (id != null && id.startsWith(LIST)) repo.listChannels(id.removePrefix(LIST)) else levels.node(id)?.let { repo.liveChannelsIn(it) } ?: repo.liveChannels(id)
    }

    /** OK on a category with levels inside: show that level, focus on its first category. */
    fun open(id: String): Boolean {
        if (isLocked(id) || !levels.open(id)) return false
        groups = levels.rows(topRows)
        groupFocusRequest = 1.coerceAtMost(groups.lastIndex)
        return true
    }

    /** Back out one level, focus on the category just left. False at the top. */
    fun up(): Boolean {
        val left = levels.up() ?: return false
        groups = levels.rows(topRows)
        groupFocusRequest = groups.indexOfFirst { it.id == left.key }.coerceAtLeast(0)
        return true
    }

    /** The name of a group, wherever it sits in the tree. */
    fun groupName(id: String?): String? = when (id) {
        null -> tr("All Channels")
        else -> groups.firstOrNull { it.id == id }?.name ?: levels.node(id)?.name
    }

    /** Favourites, Recently watched and the viewer's own lists, at the top of the groups. */
    private suspend fun shortcutGroups(): List<LiveGroup> {
        val favourites = repo.favouriteChannels()
        favouriteIds = favourites.mapTo(HashSet()) { it.id }
        lists = repo.channelLists()
        return listOf(
            LiveGroup(FAVOURITES, tr("Favourites"), favourites.size),
            LiveGroup(RECENT, tr("Recently Watched"), repo.recentChannels().size),
        ) + lists.map { l -> LiveGroup(LIST + l.id, l.name, repo.listChannels(l.id).size) }
    }

    private fun isShortcut(id: String?) = id == FAVOURITES || id == RECENT || id?.startsWith(LIST) == true

    /** The viewer's own lists, for the channel menu. */
    var lists by mutableStateOf<List<ChannelList>>(emptyList())
        private set

    /** The viewer's own list being shown, if one is. */
    val shownList: ChannelList? get() = selectedGroup?.takeIf { it.startsWith(LIST) }?.removePrefix(LIST)?.let { id -> lists.firstOrNull { it.id == id } }

    /** True when the list shown is in the viewer's order (Favourites or one of their lists), so channels can move. */
    val canMove: Boolean get() = selectedGroup == FAVOURITES || shownList != null

    /**
     * After a change to favourites, lists or hidden channels: the group rows are read again and, if
     * the change touched the list shown, so is the list, with focus on [focusId] (or where it was).
     */
    private fun refreshShortcuts(focusId: String? = channels.getOrNull(focusedIndex)?.id) {
        viewModelScope.launch {
            topRows = shortcutGroups() + topRows.filter { !isShortcut(it.id) }
            groups = levels.rows(topRows)
            val shown = selectedGroup
            if (shown != null && shown.startsWith(LIST) && lists.none { LIST + it.id == shown }) {
                // The list shown was deleted: back to all channels.
                selectedGroup = null
                channels = allChannels
            } else if (isShortcut(shown)) {
                channels = channelsOf(shown)
            }
            val at = focusId?.let { id -> channels.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
                ?: focusedIndex.coerceAtMost((channels.size - 1).coerceAtLeast(0))
            focusedIndex = at
            focusRequest = at
        }
    }

    /** Puts [channel] in the viewer's list [listId], or takes it out. */
    fun setInList(listId: String, channel: LiveChannel, on: Boolean) {
        repo.setInList(listId, channel, on)
        refreshShortcuts(channel.id)
    }

    /** Makes a list called [name] with [channel] in it; false when the name is empty or there are too many lists. */
    fun newList(name: String, channel: LiveChannel?): Boolean {
        repo.createList(name, channel) ?: return false
        refreshShortcuts(channel?.id)
        return true
    }

    fun renameList(listId: String, name: String) {
        repo.renameList(listId, name)
        refreshShortcuts()
    }

    fun deleteList(listId: String) {
        repo.deleteList(listId)
        refreshShortcuts(null)
    }

    /** Moves [channel] up ([delta] −1) or down (+1) in Favourites or the viewer's list shown. */
    fun move(channel: LiveChannel, delta: Int) {
        val list = shownList
        when {
            selectedGroup == FAVOURITES -> repo.moveFavourite(channel, delta)
            list != null -> repo.moveInList(list.id, channel, delta)
            else -> return
        }
        refreshShortcuts(channel.id)
    }

    /** Hides [channel] everywhere (Settings → Hide Groups shows it again). */
    fun hide(channel: LiveChannel) {
        repo.setChannelHidden(channel, true)
        // Focus moves to the channel after it, and the lists (and every count) are read again in place.
        val index = channels.indexOfFirst { it.id == channel.id }
        if (index >= 0) {
            channels = channels.filter { it.id != channel.id }
            focusedIndex = index.coerceAtMost(channels.size - 1).coerceAtLeast(0)
        }
        reload(keepPlace = true)
    }

    /** Ids of favourite channels, for the ♥ button. */
    var favouriteIds by mutableStateOf<Set<String>>(emptySet())
        private set

    fun toggleFavourite(channel: LiveChannel) {
        val on = channel.id !in favouriteIds
        repo.setFavourite(channel, on)
        favouriteIds = if (on) favouriteIds + channel.id else favouriteIds - channel.id
        viewModelScope.launch {
            val shortcuts = shortcutGroups()
            topRows = shortcuts + topRows.filter { !isShortcut(it.id) }
            groups = levels.rows(topRows)
            // Showing Favourites: take the channel off (or put it on) the list right away.
            if (selectedGroup == FAVOURITES) {
                channels = repo.favouriteChannels()
                focusedIndex = focusedIndex.coerceAtMost((channels.size - 1).coerceAtLeast(0))
                focusRequest = focusedIndex
            }
        }
    }

    /** A locked group's channels can't load (or be peeked at by focusing it) until the PIN is entered. */
    fun isLocked(id: String?): Boolean {
        if (id == null) return false
        groups.firstOrNull { it.id == id }?.let { return it.locked }
        val node = levels.node(id) ?: return false
        val locked = repo.lockedGroups(ContentKind.LIVE)
        return node.ids.isNotEmpty() && node.ids.all { it in locked }
    }

    fun typeDigit(digit: Char) {
        numberEntry = (numberEntry + digit).take(5)
        numberJob?.cancel()
        numberJob = viewModelScope.launch {
            delay(1200)
            val wanted = numberEntry.toIntOrNull()
            numberEntry = ""
            if (wanted != null) jumpTo(wanted)
        }
    }

    private suspend fun jumpTo(number: Int) {
        var index = channels.indexOfFirst { it.number == number }
        if (index < 0 && selectedGroup != null) {
            val all = repo.liveChannels(null)
            index = all.indexOfFirst { it.number == number }
            if (index >= 0) {
                groupJob?.cancel()
                selectedGroup = null
                channels = all
            }
        }
        if (index >= 0) {
            focusedIndex = index
            focusRequest = index
        }
    }

    companion object {
        const val ALL = "\u0000all"
        const val FAVOURITES = "\u0000favourites"
        const val RECENT = "\u0000recent"
        /** Before a viewer's own list's id, as a group id. */
        const val LIST = "\u0000list:"
    }
}
