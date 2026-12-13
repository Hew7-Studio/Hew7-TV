package dev.hew7.tv

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.GuideFormat
import dev.hew7.tv.ui.Sections
import dev.hew7.tv.data.Profile
import dev.hew7.tv.ui.trackPointerMode
import dev.hew7.tv.ui.PointerBackButton
import dev.hew7.tv.ui.Device
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import coil3.ImageLoader
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.Reminder
import dev.hew7.tv.data.VodItem
import dev.hew7.tv.guide.GuideScreen
import dev.hew7.tv.guide.ReminderDialog
import dev.hew7.tv.home.HomeScreen
import dev.hew7.tv.home.Nav
import dev.hew7.tv.home.SearchPanel
import dev.hew7.tv.live.LiveScreen
import dev.hew7.tv.live.LiveViewModel
import dev.hew7.tv.player.PlayItem
import dev.hew7.tv.settings.SettingsPanel
import dev.hew7.tv.setup.SetupApp
import dev.hew7.tv.setup.SetupViewModel
import dev.hew7.tv.setup.reloadFailure
import dev.hew7.tv.ui.Appearance
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.Backdrop
import dev.hew7.tv.ui.ExitDialog
import dev.hew7.tv.ui.WindowBar
import dev.hew7.tv.data.StartScreen
import dev.hew7.tv.ui.IntroHost
import dev.hew7.tv.ui.LocalTextStyle
import dev.hew7.tv.ui.Motion
import dev.hew7.tv.ui.PinDialog
import dev.hew7.tv.ui.PinMode
import dev.hew7.tv.ui.PinTarget
import dev.hew7.tv.ui.target
import dev.hew7.tv.data.PinCheck
import dev.hew7.tv.data.PrivateSpaces
import dev.hew7.tv.data.AppSettings
import dev.hew7.tv.adult.AdultScreen
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import dev.hew7.tv.settings.PrivatePanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.hew7.tv.ui.Tab
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.vod.MovieDetailsScreen
import dev.hew7.tv.vod.SeriesDetailsScreen
import dev.hew7.tv.vod.VodScreen
import dev.hew7.tv.vod.VodViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.sign

/** What each system gives the shared app: its image loader, its video players and a way to close. */
interface AppHost {
    /** Built again after each (re)load, so logos and posters follow the provider's current encryption choice. */
    fun images(repo: ProviderRepository): ImageLoader

    @Composable
    fun LivePlayer(repo: ProviderRepository, channels: List<LiveChannel>, start: Int, images: ImageLoader, onGuide: (Int) -> Unit, onExit: (Int) -> Unit)

    @Composable
    fun VodPlayer(repo: ProviderRepository, items: List<PlayItem>, start: Int, startPositionMs: Long, images: ImageLoader, onExit: () -> Unit)

    /** Leaves Hew7 TV (after the exit prompt). */
    fun exit()
}

/** Things the system tells the app from outside the screens. */
class AppSignals {
    /** Bumped when the app leaves the screen while unlocked, to return to the home screen locked. */
    var relock by mutableIntStateOf(0)

    /** Bumped when the remote's Guide button is handed over (by Hew7 on Android). */
    var guideRequests by mutableIntStateOf(0)

    /** A film or series to open (from Android TV's Play Next row), once the app is ready. */
    var openItem by mutableStateOf<Pair<ContentKind, String>?>(null)

    /** Set when leaving the screen closed something private: the provider in use may change. */
    var privateClosed = false

    /**
     * Leaving the screen locks the parental lock and the lock PIN again and closes the private space;
     * if anything was open, the app comes back on Home.
     */
    fun leftScreen(repo: ProviderRepository, live: LiveViewModel, vod: VodViewModel) {
        val wasPrivate = repo.openSpace != null || repo.privateInUse || repo.lockUnlocked
        val adultWasOpen = repo.adultUnlocked()
        repo.closePrivateSoon()
        repo.lockAdult()
        Sections.adultOpen = false
        if (repo.unlocked || wasPrivate || adultWasOpen) {
            if (wasPrivate) privateClosed = true
            repo.unlocked = false
            vod.invalidate()
            live.reload()
            relock++
        }
    }
}

/** A PIN to ask for; [target] null means the parental PIN. */
private class PinRequest(val mode: PinMode, val reason: String, val onOk: () -> Unit, val target: PinTarget? = null)

private enum class Panel { SEARCH, SETTINGS, PRIVATE }

private sealed interface Route {
    data object Setup : Route
    data object Live : Route
    data object Adult : Route
    data object Archive : Route
    class Player(val channels: List<LiveChannel>, val index: Int) : Route
    class Guide(val channels: List<LiveChannel>, val index: Int) : Route
    class Browse(val kind: ContentKind) : Route
    class Details(val item: VodItem) : Route
    class Vod(val items: List<PlayItem>, val index: Int, val startMs: Long) : Route
}

/** The whole of Hew7 TV: its screens, panels, dialogs and the timers behind them. */
@Composable
fun Hew7App(repo: ProviderRepository, setup: SetupViewModel, live: LiveViewModel, vod: VodViewModel, host: AppHost, signals: AppSignals) {
    // Every screen (and dialog) uses the font Hew7 uses.
    // The layout stays left to right in every language (only the words change).
    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = Appearance.fontFamily),
        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr,
    ) { IntroHost { Box(Modifier.fillMaxSize().trackPointerMode()
        // Any key or touch counts as using the app, for the Adult section's auto-lock.
        .onPreviewKeyEvent { repo.touchAdult(); false }
        .pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); repo.touchAdult() } } }) {
        // Screens stack up as you go in; Back takes the top one off.
        var stack by remember { mutableStateOf(listOf<Route>(Route.Setup)) }
        var due by remember { mutableStateOf<Reminder?>(null) }
        var pin by remember { mutableStateOf<PinRequest?>(null) }
        // Search and Settings open as side panels over the current screen, which stays as it was.
        var panel by remember { mutableStateOf<Panel?>(null) }
        // Lists changed in a panel read again when it closes, so the screen below doesn't move focus meanwhile.
        var listsDirty by remember { mutableStateOf(false) }
        // The panel just closed with Back; focus goes back to its button.
        var returnTo by remember { mutableStateOf<Panel?>(null) }
        val scope = rememberCoroutineScope()
        val searchButton = remember { FocusRequester() }
        val settingsButton = remember { FocusRequester() }
        // A section opened from the top bar (or at start) lands on its pill; one come back to does not.
        var landOnTab by remember { mutableStateOf(true) }
        val route = stack.last()
        val ready = setup.screen as? SetupViewModel.Screen.Ready
        val images = remember(ready?.summary?.loadedAt) { host.images(repo) }

        fun push(r: Route) { panel = null; landOnTab = false; stack = stack + r }
        fun pop() {
            if (stack.size <= 1) return
            // Back from a section to Home lands on the Home pill, as if Home were chosen in the top bar.
            landOnTab = stack.size == 2 && (stack.last() is Route.Live || stack.last() is Route.Browse || stack.last() is Route.Adult || stack.last() is Route.Archive)
            stack = stack.dropLast(1)
        }
        fun replaceTop(r: Route) { stack = stack.dropLast(1) + r }
        fun requestPin(mode: PinMode, reason: String, onOk: () -> Unit) { pin = PinRequest(mode, reason, onOk) }
        fun requestPinFor(mode: PinMode, reason: String, target: PinTarget, onOk: () -> Unit) { pin = PinRequest(mode, reason, onOk, target) }

        /** Runs [action] straight away, or after the PIN when parental lock is on and locked. */
        fun withPin(reason: String, action: () -> Unit) {
            if (repo.settings.hasPin && !repo.unlocked) requestPin(PinMode.VERIFY, reason, action) else action()
        }

        /** After unlocking, or changing hidden or locked groups, every list reads again. */
        fun listsChanged() {
            vod.invalidate()
            live.reload()
        }

        fun unlockThen(after: () -> Unit) = requestPinFor(PinMode.VERIFY, tr("This group is locked."), groupUnlock(repo)) {
            listsChanged()
            after()
        }

        /** Runs [action] for [channel], after the lock PIN if it's locked privately. */
        fun channelThen(channel: LiveChannel?, action: () -> Unit) {
            if (channel == null || !repo.isLockedChannel(channel)) action()
            else requestPinFor(PinMode.VERIFY, tr("This channel is locked."), repo.settings.lockPin.target()) {
                repo.lockUnlocked = true
                listsChanged()
                action()
            }
        }

        /** Locks the Adult section: its pill goes, and if it (or something opened from it) shows, the app returns Home. */
        fun lockAdultNow() {
            repo.lockAdult()
            Sections.adultOpen = false
            // As reset() does (it's declared further down).
            if (stack.any { it == Route.Adult }) { panel = null; listsDirty = false; landOnTab = true; stack = listOf(Route.Setup) }
        }

        /**
         * A private space's code typed in Search: it's checked off the main thread, and nothing shows unless it opens.
         * The Adult section's code (*#word*#) asks for its PIN instead; any other such word does nothing at all.
         */
        fun openCode(code: String) {
            if (AppSettings.adultWordIn(code) != null) {
                if (repo.settings.isAdultCode(code)) requestPinFor(PinMode.VERIFY, tr("To open this section."), repo.settings.adultPin.target()) {
                    repo.unlockAdult()
                    dev.hew7.tv.adult.forgetAdultPlace()
                    Sections.adultOpen = true
                    panel = null
                    landOnTab = true
                    stack = listOf(Route.Setup, Route.Adult)
                }
                return
            }
            scope.launch {
                if (withContext(Dispatchers.Default) { repo.openPrivate(code) }) { listsChanged(); panel = Panel.PRIVATE }
            }
        }

        /** The new-space word typed in Search: choose a code, then the new (or matching) space opens. */
        fun newSpace() = requestPinFor(PinMode.CREATE, tr("Choose a code for a new private space. To open it later, type the code in Search."),
            PinTarget(PrivateSpaces.MAX_CODE, { PinCheck.Ok }, { code -> if (repo.createPrivate(code)) null else tr("Choose a different code.") }, { null }, word = "code", minLength = PrivateSpaces.MIN_CODE)) {
            listsChanged()
            panel = Panel.PRIVATE
        }

        /** [channels] for the player, less privately locked ones (channel up/down skips them), keeping [index]'s. */
        fun playable(channels: List<LiveChannel>, index: Int): Route.Player {
            val chosen = channels.getOrNull(index)
            val list = channels.filter { it === chosen || !repo.isLockedChannel(it) }
            return Route.Player(list, list.indexOf(chosen).coerceAtLeast(0))
        }

        /** Back to the first screen, with no panel open (reload, change provider, relock). */
        fun reset() {
            panel = null
            listsDirty = false
            landOnTab = true
            stack = listOf(Route.Setup)
        }

        LaunchedEffect(signals.relock) {
            if (signals.relock <= 0) return@LaunchedEffect
            reset()
            if (signals.privateClosed) {
                signals.privateClosed = false
                // A private provider being added is dropped, with what was typed for it.
                if (setup.screen is SetupViewModel.Screen.Setup) setup.cancelSetup()
                scope.launch {
                    repo.closePrivate()
                    listsChanged()
                    setup.refresh()
                }
            }
        }

        fun closePanel() {
            returnTo = panel
            panel = null
            if (listsDirty) { listsDirty = false; listsChanged() }
        }

        fun reload() {
            reset()
            vod.invalidate()
            setup.reload()
        }

        /** The top bar's sections sit side by side under Home: Back from any of them returns Home. */
        fun open(tab: Tab) {
            val target = when (tab) {
                Tab.HOME -> null
                Tab.LIVE -> Route.Live.also { if (route !is Route.Live || live.radio) { live.radio = false; live.reload() } }
                Tab.RADIO -> Route.Live.also { if (route !is Route.Live || !live.radio) { live.radio = true; live.reload() } }
                Tab.MOVIES -> Route.Browse(ContentKind.MOVIE).also { vod.movies.reload() }
                Tab.SERIES -> Route.Browse(ContentKind.SERIES).also { vod.series.reload() }
                Tab.ARCHIVE -> Route.Archive
                Tab.ADULT -> Route.Adult.takeIf { repo.adultUnlocked() }
            }
            landOnTab = true
            stack = listOfNotNull(Route.Setup, target)
        }

        val nav = Nav(
            tab = ::open,
            search = { panel = Panel.SEARCH },
            reload = ::reload,
            settings = { panel = Panel.SETTINGS },
            searchFocus = searchButton,
            settingsFocus = settingsButton,
            landOnTab = landOnTab,
        )

        /** Plays a film from where it was left off. */
        fun playMovie(item: VodItem) {
            val locator = item.locator ?: return
            scope.launch {
                val key = "m:${item.id}"
                val start = repo.progress(key)?.positionMs ?: 0L
                push(Route.Vod(listOf(PlayItem(key, item.kind, item.id, null, item.name, item.year, item.image, locator)), 0, start))
            }
        }

        /** Leaving the live player or guide: focus the channel that was on, found by its id. */
        /**
         * A channel picked from a short list (Home's favourites and recent, Search) is a shortcut into
         * Live TV: it plays with Live TV opened at its group behind it, so channel up/down moves through
         * that group and Back lands on the channel in Live TV's list, not on Home. A channel that isn't
         * in Live TV's lists (hidden or locked group) just plays from the short list.
         */
        fun watchInItsList(channels: List<LiveChannel>, index: Int) {
            val channel = channels.getOrNull(index) ?: return
            channelThen(channel) { scope.launch {
                val list = live.showChannel(channel)
                if (list == null) {
                    push(playable(channels, index))
                    return@launch
                }
                panel = null
                landOnTab = false
                stack = listOf(Route.Setup, Route.Live, playable(list, list.indexOfFirst { it.id == channel.id }))
            } }
        }

        // The subtitle look chosen in Settings, for every player.
        LaunchedEffect(Unit) { dev.hew7.tv.player.SubtitleAppearance.look = dev.hew7.tv.player.SubtitleLook.parse(repo.settings.subtitleLook) }

        // The start screen chosen in Settings, once per app start, as soon as the lists are ready.
        var started by remember { mutableStateOf(false) }
        LaunchedEffect(ready != null) {
            if (ready == null || started) return@LaunchedEffect
            started = true
            when (repo.settings.startScreen) {
                StartScreen.HOME -> Unit
                StartScreen.LIVE -> open(Tab.LIVE)
                StartScreen.LAST_CHANNEL -> repo.recentChannels().firstOrNull()?.let { last -> watchInItsList(listOf(last), 0) }
            }
        }

        fun backToLive(channels: List<LiveChannel>, index: Int) {
            live.returnTo(channels.getOrNull(index)?.id)
            pop()
        }

        BackHandler(enabled = stack.size > 1) { pop() }
        // Back on the home screen asks first; a second Back (in the prompt) leaves.
        var askExit by remember { mutableStateOf(false) }
        // Only on a TV: on a PC you close the window as with any app, so there's nothing to ask.
        BackHandler(enabled = Device.isTv && stack.size == 1 && ready != null && panel == null) { askExit = true }
        if (askExit) ExitDialog(onExit = { askExit = false; host.exit() }, onStay = { askExit = false })

        // The Guide button: from the player, the guide of that channel list; from anywhere else,
        // the guide of every channel. Nothing happens before a provider is set up.
        var guidesHandled by remember { mutableIntStateOf(0) }
        // A Play Next card: that title's page, if it's still there and shown (never past the parental lock).
        LaunchedEffect(signals.openItem, ready != null) {
            val (kind, id) = signals.openItem ?: return@LaunchedEffect
            if (ready == null) return@LaunchedEffect
            signals.openItem = null
            val item = repo.vodItem(kind, id) ?: return@LaunchedEffect
            if (repo.isVisible(kind, item.groupId)) push(Route.Details(item))
        }
        LaunchedEffect(signals.guideRequests, ready != null) {
            if (signals.guideRequests == guidesHandled || ready == null) return@LaunchedEffect
            guidesHandled = signals.guideRequests
            when (val top = stack.last()) {
                is Route.Guide -> Unit
                is Route.Player -> replaceTop(Route.Guide(top.channels, top.index))
                else -> push(Route.Guide(repo.liveChannels(null), 0))
            }
        }

        // Screens slide in from the side the viewer is heading to (see screenTransition).
        AnimatedContent(stack, transitionSpec = { screenTransition(initialState, targetState) }, contentKey = { it.last() }, label = "screens") { shown -> when (val r = shown.last()) {
            Route.Setup -> SetupApp(setup) { summary, error ->
                // Built afresh for another provider (the screen itself may not change); new lists refresh it in place.
                key(repo.currentProfile()) { HomeScreen(
                    repo, images, error?.let(::reloadFailure) ?: setup.notice, nav, listsVersion = summary.loadedAt,
                    onOpen = { item -> push(Route.Details(item)) },
                    onPlay = { item -> if (item.locator != null) playMovie(item) else push(Route.Details(item)) },
                    // A film plays straight away; a series opens on the episode left off.
                    onResume = { item, _ -> if (item.locator != null) playMovie(item) else push(Route.Details(item)) },
                    onWatch = ::watchInItsList,
                ) }
            }
            Route.Live -> LiveScreen(
                live, images, nav,
                onWatch = { channels, index -> channelThen(channels.getOrNull(index)) { push(playable(channels, index)) } },
                // The guide always lists every channel, starting at the one in focus.
                onGuide = { channel ->
                    val start = live.allChannels.indexOfFirst { it.id == channel?.id }.coerceAtLeast(0)
                    push(Route.Guide(live.allChannels, start))
                },
                onUnlock = { unlockThen {} },
            )
            Route.Archive -> dev.hew7.tv.archive.ArchiveScreen(repo, images, nav) { item -> push(Route.Vod(listOf(item), 0, 0)) }
            Route.Adult -> AdultScreen(
                repo, images, nav,
                onOpen = { item -> push(Route.Details(item)) },
                onResume = { item, _ -> if (item.locator != null) playMovie(item) else push(Route.Details(item)) },
                onWatch = { channels, index -> push(Route.Player(channels, index)) },
                onLock = ::lockAdultNow,
                onChangePin = { done -> requestPinFor(PinMode.CREATE, tr("Choose a new PIN for this section."), repo.settings.adultPin.target(), done) },
            )
            is Route.Player -> host.LivePlayer(
                repo, r.channels, r.index, images,
                onGuide = { index -> replaceTop(Route.Guide(r.channels, index)) },
                onExit = { last -> backToLive(r.channels, last) },
            )
            is Route.Guide -> GuideScreen(
                repo, r.channels, r.index, images,
                onWatch = { index -> channelThen(r.channels.getOrNull(index)) { replaceTop(playable(r.channels, index)) } },
                onBack = { index -> backToLive(r.channels, index) },
                // A past programme plays like a film (pause, seek), from the channel's archive.
                onCatchUp = { channel, programme, locator ->
                    push(Route.Vod(listOf(PlayItem("c:${channel.id}:${programme.start}", ContentKind.LIVE, channel.id, null,
                        programme.title, channel.name + " · " + GuideFormat.range(programme), channel.image, locator)), 0, 0))
                },
            )
            is Route.Browse -> {
                val browser = vod.browser(r.kind)
                LaunchedEffect(Unit) { browser.open() }
                VodScreen(
                    browser, images, nav,
                    onUnlock = { unlockThen { browser.reload() } },
                    onOpen = { item -> push(Route.Details(item)) },
                )
            }
            is Route.Details ->
                if (r.item.locator != null) {
                    MovieDetailsScreen(repo, r.item, images, onOpen = { push(Route.Details(it)) }) { item, startMs -> push(Route.Vod(listOf(item), 0, startMs)) }
                } else {
                    SeriesDetailsScreen(repo, r.item, images) { items, index, startMs -> push(Route.Vod(items, index, startMs)) }
                }
            is Route.Vod -> host.VodPlayer(repo, r.items, r.index, r.startMs, images) { pop() }
        } }

        // Back on the screen below, focus returns to the button that opened the panel.
        LaunchedEffect(returnTo) {
            val closed = returnTo ?: return@LaunchedEffect
            delay(50)
            runCatching { (if (closed == Panel.SETTINGS) settingsButton else searchButton).requestFocus() }
            returnTo = null
        }

        // Panels fade in over the screen; the panel itself slides in from the right (SidePanel).
        AnimatedContent(panel, transitionSpec = { fadeIn(Motion.spec(200)) togetherWith fadeOut(Motion.spec(160)) }, label = "panel") { shownPanel -> when (shownPanel) {
            Panel.SEARCH -> SearchPanel(
                repo, images,
                onClose = ::closePanel,
                onOpen = { item -> push(Route.Details(item)) },
                onWatch = ::watchInItsList,
                onCode = ::openCode,
                onNewSpace = ::newSpace,
            )
            Panel.PRIVATE -> PrivatePanel(
                repo,
                onClose = ::closePanel,
                onSwitchProvider = { id ->
                    scope.launch {
                        reset()
                        repo.switchTo(id)
                        setup.refresh(fetchIfDue = true)
                    }
                },
                onAddProvider = {
                    repo.addingPrivate = true
                    reset()
                    setup.startAdding()
                },
                onCloseSpace = {
                    scope.launch {
                        reset()
                        repo.closePrivate()
                        listsChanged()
                        setup.refresh()
                    }
                },
                requestPin = ::requestPinFor,
                onListsChanged = { listsDirty = true },
            )
            Panel.SETTINGS -> SettingsPanel(
                repo, ready?.summary, ready?.error,
                onClose = ::closePanel,
                onPlay = { push(Route.Vod(listOf(it), 0, 0)) },
                onReload = ::reload,
                // With parental lock on, adding, changing or removing a provider needs the PIN.
                onChangeProvider = {
                    withPin(tr("To remove the provider.")) {
                        reset()
                        setup.changeProvider()
                    }
                },
                onEditProvider = {
                    withPin(tr("To change the provider's details.")) {
                        reset()
                        setup.startEditing()
                    }
                },
                onAddProvider = {
                    withPin(tr("To add a provider.")) {
                        repo.addingPrivate = false
                        reset()
                        setup.startAdding()
                    }
                },
                // Switching only changes which saved provider is shown, so it needs no parental PIN;
                // a provider locked privately needs the lock PIN.
                onSwitchProvider = { id ->
                    fun switch() = scope.launch {
                        reset()
                        repo.switchTo(id)
                        setup.refresh(fetchIfDue = true)
                    }
                    if (repo.isProviderLocked(id)) requestPinFor(PinMode.VERIFY, tr("This provider is locked."), repo.settings.lockPin.target()) {
                        repo.lockUnlocked = true
                        switch()
                    } else switch()
                },
                requestPin = ::requestPin,
                onListsChanged = { listsDirty = true },
            )
            null -> Unit
        } }

        // A PC window's search box acts through these.
        SideEffect {
            WindowBar.ready = ready != null
            WindowBar.open = { item -> push(Route.Details(item)) }
            WindowBar.watch = ::watchInItsList
            WindowBar.code = ::openCode
            WindowBar.newSpace = ::newSpace
        }

        // The top bar's sections follow the provider in use: its kind's names, and only what it has.
        // A portal's pages coming in can add a section (its series show up as they're found).
        val portalPages by repo.portalVersion.collectAsState()
        LaunchedEffect(repo.currentProfile(), ready?.summary, portalPages) {
            val s = if (portalPages > 0 && ready != null) repo.savedSummary() ?: ready.summary else ready?.summary
            val kind = repo.profiles.all().firstOrNull { it.id == repo.currentProfile() }?.kind
            val type = when (kind) {
                Profile.Kind.PORTAL -> tr("MAG portal")
                Profile.Kind.PACKAGE -> tr("Xtream package")
                Profile.Kind.LOGIN -> tr("Xtream login")
                Profile.Kind.PLAYLIST -> tr("Playlist")
                null -> null
            }
            Sections.update(type.takeIf { s != null }, kind == Profile.Kind.PORTAL, s?.movies ?: 0, s?.series ?: 0, s?.sections)
        }
        // Whether TV Archive shows even when the portal doesn't list it: once per load (not per page of films).
        LaunchedEffect(repo.currentProfile(), ready?.summary?.loadedAt) {
            Sections.archiveChannels = ready != null && repo.isPortal() && repo.hasArchive()
        }

        // A different provider (switched, added or removed) or a reload: every list reads again.
        var shownProvider by remember { mutableStateOf(repo.currentProfile() to ready?.summary?.loadedAt) }
        LaunchedEffect(repo.currentProfile(), ready?.summary?.loadedAt) {
            val now = repo.currentProfile() to ready?.summary?.loadedAt
            if (now != shownProvider && ready != null) {
                // The same provider refreshed in the background keeps Live TV's place (group, channel).
                val sameProvider = now.first == shownProvider.first
                shownProvider = now
                vod.invalidate()
                live.reload(keepPlace = sameProvider)
            }
        }

        // Automatic refresh (Settings): shortly after the app opens (the home screen loads first), then
        // every 15 minutes, but only while the home screen shows with no panel open, so nothing moves
        // under the viewer and nothing competes with what's playing.
        LaunchedEffect(ready != null) {
            if (ready == null) return@LaunchedEffect
            repo.afterStartUp()
            if (stack.size == 1 && panel == null) setup.refreshIfDue(opening = true)
        }
        LaunchedEffect(Unit) {
            while (true) {
                delay(15 * 60_000L)
                if (stack.size == 1 && panel == null) setup.refreshIfDue(opening = false)
            }
        }

        // The background follows its setting, the light or dark theme, and (when Automatic) the clock.
        LaunchedEffect(Tokens.dark, Backdrop.choiceVersion) {
            while (true) {
                val s = repo.settings
                Backdrop.show(Backdrop.resolve(s.backgroundChoice, s.backgroundInterval, System.currentTimeMillis()), Tokens.dark)
                delay(60_000)
            }
        }

        // A package running on a backup server goes back to its main one once that answers again.
        LaunchedEffect(Unit) {
            while (true) {
                delay(5 * 60_000L)
                runCatching { repo.returnToMainServer() }
            }
        }

        // The Adult section locks by itself once the app is left untouched for its chosen time (watching counts as use).
        LaunchedEffect(Unit) {
            while (true) {
                delay(1_000)
                if (!Sections.adultOpen) continue
                if (stack.last().let { it is Route.Player || it is Route.Vod }) repo.touchAdult()
                if (!repo.adultUnlocked()) lockAdultNow()
            }
        }

        // Reminders pop up while Hew7 TV is open, about a minute before the programme starts.
        LaunchedEffect(Unit) {
            while (true) {
                if (due == null && stack.last() !is Route.Setup) {
                    val now = System.currentTimeMillis() / 1000
                    due = repo.reminders().firstOrNull { it.start <= now + 60 && it.stop > now && !repo.isPrivatelyHidden(it.itemId) }
                }
                delay(20_000)
            }
        }
        // A message the provider sent through its portal (a MAG box shows these too), once.
        val portalMessage by repo.portalMessage.collectAsState()
        portalMessage?.let { m ->
            dev.hew7.tv.ui.MessageDialog(tr("Message from your provider"), m.text) { repo.portalMessage.value = null }
        }
        pin?.let { p ->
            PinDialog(p.target ?: repo.settings.parentalPin.target(), p.mode, p.reason, onDone = { pin = null; p.onOk() }, onCancel = { pin = null })
        }
        // With a mouse or touch, a ← to go back (the players have their own on-screen controls).
        PointerBackButton(show = stack.last() !is Route.Player && stack.last() !is Route.Vod)
        due?.let { reminder ->
            ReminderDialog(
                reminder,
                onWatch = {
                    due = null
                    scope.launch {
                        repo.removeReminder(reminder)
                        val channel = repo.liveChannel(reminder.itemId) ?: return@launch
                        val inList = live.channels.indexOfFirst { it.id == channel.id }
                        channelThen(channel) { push(if (inList >= 0) playable(live.channels, inList) else Route.Player(listOf(channel), 0)) }
                    }
                },
                onDismiss = {
                    due = null
                    scope.launch { repo.removeReminder(reminder) }
                },
            )
        }
    } } }
}

/**
 * Going deeper or to a section further right, the new screen arrives from the right and the old
 * one leaves to the left; going back or left, the other way. Screens with a video player change
 * at once, so two players never run together on a TV with little memory. The old screen fades out
 * first and the new one comes in as it goes: with glass panels, two screens at once would show
 * through each other (two top bars, one page through the other).
 */
private fun screenTransition(from: List<Route>, to: List<Route>): ContentTransform {
    val a = from.last()
    val b = to.last()
    val video = { r: Route -> r is Route.Player || r is Route.Vod }
    if (!Motion.enabled || video(a) || video(b)) return EnterTransition.None togetherWith ExitTransition.None
    val dir = when {
        to.size > from.size -> 1
        to.size < from.size -> -1
        else -> (tabIndex(b) - tabIndex(a)).sign.takeIf { it != 0 } ?: 1
    }
    return (slideInHorizontally(Motion.spec(320, delay = 70)) { it * dir / 8 } + fadeIn(Motion.spec(240, delay = 70))) togetherWith
        (slideOutHorizontally(Motion.spec(90)) { -it * dir / 16 } + fadeOut(Motion.spec(90)))
}

/** Position in the top bar's sections, left to right. */
private fun tabIndex(r: Route): Int = when (r) {
    Route.Setup -> 0
    Route.Live -> 1
    is Route.Browse -> if (r.kind == ContentKind.MOVIE) 2 else 3
    Route.Archive -> 5
    Route.Adult -> 6
    else -> 0
}

/**
 * The PIN prompt for a locked group: the parental PIN, the lock PIN or either, whichever locks apply.
 * With both on, a right parental PIN opens Parental Lock; anything else is checked (and counted) as
 * the lock PIN.
 */
private fun groupUnlock(repo: ProviderRepository): PinTarget {
    val parental = repo.settings.parentalPin
    val lock = repo.settings.lockPin
    val parentalOn = parental.isSet && !repo.unlocked
    val privateOn = repo.privateLocksApply()
    return PinTarget(
        dev.hew7.tv.data.PinStore.PIN_LENGTH,
        check = { pin ->
            if (parentalOn && (!privateOn || parental.matches(pin))) {
                parental.check(pin).also { if (it == PinCheck.Ok) repo.unlocked = true }
            } else lock.check(pin).also { if (it == PinCheck.Ok) repo.lockUnlocked = true }
        },
        save = { null },
        lockoutLeft = { listOfNotNull(parental.lockoutLeft().takeIf { parentalOn && !privateOn }, lock.lockoutLeft().takeIf { privateOn }).maxOrNull() },
    )
}
