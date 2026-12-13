package dev.hew7.tv.settings

import dev.hew7.tv.core.provider.StreamLocator
import dev.hew7.tv.player.PlayItem
import dev.hew7.tv.record.Recording
import dev.hew7.tv.record.Recordings
import dev.hew7.tv.i18n.tr
import kotlinx.coroutines.launch
import androidx.compose.ui.text.input.KeyboardType
import dev.hew7.tv.ui.TvTextField
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.horizontalScroll
import dev.hew7.tv.player.SubtitlePosition
import dev.hew7.tv.player.SubtitleLook
import dev.hew7.tv.player.SubtitleFont
import dev.hew7.tv.player.SubtitleEdge
import dev.hew7.tv.player.SubtitleCue
import dev.hew7.tv.player.SubtitleCorners
import dev.hew7.tv.player.SubtitleColor
import dev.hew7.tv.player.SubtitleBackground
import dev.hew7.tv.player.SubtitleAppearance
import dev.hew7.tv.ui.Sections
import dev.hew7.tv.ui.Tab
import dev.hew7.tv.ui.LocalTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.lazy.rememberLazyListState
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.Device
import dev.hew7.tv.ui.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.platform.AppInfo
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.data.AutoRefresh
import dev.hew7.tv.data.StartScreen
import dev.hew7.tv.data.AppSettings
import dev.hew7.tv.data.Hew7Status
import dev.hew7.tv.data.LiveGroup
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.SavedSummary
import dev.hew7.tv.setup.ProviderPanel
import dev.hew7.tv.player.AudioOutput
import dev.hew7.tv.player.StreamQuality
import dev.hew7.tv.player.SubtitleSize
import dev.hew7.tv.core.sun.SunDay
import dev.hew7.tv.ui.Backdrop
import dev.hew7.tv.ui.BackdropInterval
import dev.hew7.tv.ui.BackdropStyle
import dev.hew7.tv.ui.Appearance
import dev.hew7.tv.ui.Motion
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.KeyHints
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.data.Profiles
import dev.hew7.tv.ui.LineIcon
import dev.hew7.tv.ui.PinMode
import dev.hew7.tv.ui.SidePanel
import dev.hew7.tv.ui.ThemeChoice
import dev.hew7.tv.ui.Tokens
import java.text.DateFormat
import java.util.Date

private enum class Page(private val labelEn: String) { GRID("Settings"), PROVIDER("Provider"), PORTAL("Portal"), REFRESH("Automatic Refresh"), THEME("Theme"), FONT("Font"), BACKGROUND("Background"), LOCK("Parental Lock"), HIDE("Hide Groups"), AV("Audio & Video"), SUBS("Subtitles & Language"), SUB_LOOK("Subtitle Appearance"), START("Start Screen"), LANGUAGE("Language"), RECORDINGS("Recordings & Downloads"), BACKUP("Backup & Restore"), ABOUT("About");

    val label: String get() = tr(labelEn)
}

/**
 * Settings, as the canvas's side panel over the current screen: a grid of tiles, each showing its
 * current value. Simple choices (theme) change in place; the rest open a page inside the panel,
 * and Back returns to the grid. While Hew7 is there its font is used; otherwise Font is chosen here.
 * [requestPin] shows the PIN dialog and runs its callback on success.
 */
@Composable
fun SettingsPanel(
    repo: ProviderRepository,
    summary: SavedSummary?,
    reloadError: ProviderError?,
    onClose: () -> Unit,
    onReload: () -> Unit,
    onChangeProvider: () -> Unit,
    onEditProvider: () -> Unit,
    onAddProvider: () -> Unit,
    onSwitchProvider: (String) -> Unit,
    requestPin: (PinMode, String, () -> Unit) -> Unit,
    onListsChanged: () -> Unit,
    onPlay: (PlayItem) -> Unit = {},
) {
    var page by remember { mutableStateOf(Page.GRID) }
    // Bumped after anything that changes what the pages show (PIN set, unlocked, a toggle).
    var version by remember { mutableIntStateOf(0) }
    val tiles = remember { Page.entries.associateWith { FocusRequester() } }
    val pageFocus = remember { FocusRequester() }
    // Where focus goes next: a tile after returning to the grid, or the page after it opens or
    // after a PIN dialog closes (the button that opened it may be gone by then).
    var refocus by remember { mutableStateOf<Page?>(Page.GRID) }
    var lastTile by remember { mutableStateOf(Page.PROVIDER) }
    var theme by remember { mutableStateOf(repo.settings.themeChoice) }

    fun go(p: Page) {
        if (p != Page.GRID) lastTile = p
        page = p
        refocus = p
    }

    LaunchedEffect(version, refocus) {
        val p = refocus ?: return@LaunchedEffect
        kotlinx.coroutines.delay(60)
        runCatching { if (p == Page.GRID) tiles.getValue(lastTile).requestFocus() else pageFocus.requestFocus() }
        refocus = null
    }
    // Back, or a tap outside the panel, goes back one page; from the grid it closes Settings.
    fun back() { if (page == Page.GRID) onClose() else go(if (page == Page.SUB_LOOK) Page.SUBS else Page.GRID) }
    BackHandler(onBack = ::back)
    // When each saved provider's subscription ends, for the providers list and the account tile.
    var expiries by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    // A portal's sections with their counts so far (they grow as categories are opened).
    var portalCounts by remember { mutableStateOf<dev.hew7.tv.data.PortalCounts?>(null) }
    LaunchedEffect(Unit) { expiries = repo.expiries(); portalCounts = repo.portalCounts() }

    SidePanel(page.label, onDismiss = ::back) {
        when (page) {
            Page.GRID -> {
                val s = repo.settings
                val hidden = s.hidden().size
                val tilesDef = listOf(
                    Tile(Page.PROVIDER, tr("Playlists & Account"), Icons.account, run {
                        val saved = repo.profiles.all()
                        val name = saved.firstOrNull { it.id == repo.currentProfile() }?.name ?: summary?.source ?: tr("Not set up")
                        val until = expiries[repo.currentProfile()]?.let { " · " + expiryText(it) } ?: ""
                        (if (saved.size > 1) "${name} · ${saved.size} saved" else name) + until
                    }) { go(Page.PROVIDER) },
                    // A MAG portal's own settings, as on a MAG box.
                    Tile(Page.PORTAL, tr("Portal"), Icons.tv, tr("Account, language and device")) { go(Page.PORTAL) }.takeIf { repo.isPortal() },
                    Tile(null, tr("Refresh Content"), Icons.reload, summary?.let {
                        tr("Last updated ") + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it.loadedAt))
                    } ?: tr("Nothing to refresh"), onReload),
                    Tile(Page.REFRESH, tr("Automatic Refresh"), Icons.reload, s.autoRefresh.label) { go(Page.REFRESH) },
                    Tile(Page.THEME, tr("Theme"), Icons.theme, when (theme) {
                        ThemeChoice.AUTO, ThemeChoice.HEW7 -> theme.label + " · " + (if (Tokens.dark) "dark" else "light") + " now"
                        else -> theme.label
                    }) { go(Page.THEME) },
                    // Hew7 sets the font while it's there; otherwise it's chosen here.
                    Tile(Page.FONT, tr("Font"), Icons.theme, Appearance.fontLabel(s.fontChoice ?: "MANROPE")) { go(Page.FONT) }
                        .takeIf { Appearance.hew7 !is Hew7Status.Ok },
                    Tile(Page.BACKGROUND, tr("Background"), Icons.theme, run {
                        if (s.backgroundChoice == Backdrop.AUTO) tr("Automatic · ") + s.backgroundInterval.label.lowercase() + " · " + Backdrop.style.label + " now"
                        else BackdropStyle.entries.firstOrNull { it.name == s.backgroundChoice }?.label ?: tr("Automatic")
                    }) { go(Page.BACKGROUND) },
                    Tile(null, tr("Animations"), Icons.play, if (s.animations) (if (Motion.enabled) tr("On") else tr("Off in {}'s settings", Device.system)) else tr("Off")) {
                        s.animations = !s.animations
                        Motion.update(s.animations)
                    },
                    Tile(Page.LOCK, tr("Parental Lock"), Icons.lock, if (s.hasPin) tr("On · PIN for locked groups") else tr("Off")) { go(Page.LOCK) },
                    Tile(Page.HIDE, tr("Hide Groups"), Icons.hide, if (hidden == 0) tr("None hidden") else "${hidden} hidden") { go(Page.HIDE) },
                    // Dolby passthrough and tunnelled playback are a TV's hardware; a PC decodes everything itself.
                    Tile(Page.AV, tr("Audio & Video"), Icons.play, tr("Dolby/DTS: ") + audioOutputOf(s).label.lowercase()) { go(Page.AV) }.takeIf { Device.isTv },
                    Tile(Page.SUBS, tr("Subtitles & Language"), Icons.guide, listOf(
                        s.audioLanguage?.let { StreamQuality.languageName(it) } ?: tr("Any language"),
                        "subtitles " + (s.subtitleLanguage?.let { StreamQuality.languageName(it) ?: "on" } ?: "off"),
                    ).joinToString(" · ")) { go(Page.SUBS) },
                    Tile(Page.START, tr("Start Screen"), Icons.play, s.startScreen.label) { go(Page.START) },
                    Tile(Page.LANGUAGE, tr("Language"), Icons.search, languageName(s.language)) { go(Page.LANGUAGE) },
                    // Only where this system can record.
                    Recordings.offered?.let { r ->
                        val done = r.items.count { it.state == Recording.State.DONE }
                        val coming = r.items.count { it.state == Recording.State.SCHEDULED || it.state == Recording.State.RECORDING }
                        Tile(Page.RECORDINGS, tr("Recordings & Downloads"), Icons.play, tr("{} saved · {} to come", done, coming)) {
                            // Files play straight from disk, so with parental lock on they're behind the PIN like a locked group.
                            if (repo.settings.hasPin && !repo.unlocked) requestPin(PinMode.VERIFY, tr("To open recordings and downloads.")) {
                                repo.unlocked = true
                                onListsChanged()
                                go(Page.RECORDINGS)
                            } else go(Page.RECORDINGS)
                        }
                    },
                    // Only where this system can save and open files (many TVs can't).
                    Tile(Page.BACKUP, tr("Backup & Restore"), Icons.lock, tr("Encrypted, with your password")) { go(Page.BACKUP) }
                        .takeIf { Device.saveBackupFile != null && Device.pickBackupFile != null },
                    Tile(Page.ABOUT, tr("About"), Icons.info, tr("Version {}", AppInfo.versionName)) { go(Page.ABOUT) },
                    // Recordings carry on: they run in the background with their own notification.
                    Device.exitApp?.let { exit -> Tile(null, tr("Exit Hew7 TV"), Icons.power, tr("Close the app fully")) { exit() } },
                ).filterNotNull()
                // Scrolls where the tiles don't all fit (a phone held sideways); focus moving down scrolls it on TV.
                val tileScroll = rememberScrollState()
                Column(Modifier.weight(1f).verticalScroll(tileScroll).dragScroll(tileScroll), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    tilesDef.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            pair.forEach { t ->
                                val focus = t.page?.let { Modifier.focusRequester(tiles.getValue(it)) } ?: Modifier
                                SettingTile(t, Modifier.weight(1f).then(focus))
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KeyHints("OK" to "Change", "Back" to "Close")
                    Spacer(Modifier.weight(1f))
                    // Only while Hew7 is there and sharing its look; otherwise the font is chosen here.
                    if (Appearance.hew7 is Hew7Status.Ok) Text(tr("Font and remote buttons come from Hew7"), color = Tokens.Muted, fontSize = 9.5.sp)
                }
            }
            else -> Column(
                Modifier.fillMaxWidth().weight(1f).focusRequester(pageFocus).focusGroup()
                    // The providers page can be long (up to ten saved); focus moving down scrolls it.
                    .then(if (page == Page.PROVIDER || page == Page.PORTAL || page == Page.REFRESH || page == Page.BACKGROUND || page == Page.SUB_LOOK || page == Page.BACKUP || page == Page.RECORDINGS) rememberScrollState().let { Modifier.verticalScroll(it).dragScroll(it) } else Modifier),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                when (page) {
                    Page.PROVIDER -> {
                        val saved = repo.profiles.all()
                        val current = repo.currentProfile()
                        val lockedIds = if (repo.settings.lockPin.isSet) repo.privateSpaces.lockedProviders() else emptySet()
                        if (summary != null) ProviderPanel(summary, reloadError, repo.packageServers(), onReload, onEditProvider, onChangeProvider, title = saved.firstOrNull { it.id == current }?.name, portal = portalCounts)
                        else Body(tr("No provider is set up yet."))
                        Spacer(Modifier.height(4.dp))
                        Kicker(tr("Saved providers · {} of {}", saved.size, Profiles.MAX))
                        // The others: OK switches to one; the lists and history of each stay with it.
                        saved.forEach { p ->
                            val inUse = p.id == current
                            val locked = p.id in lockedIds
                            val until = expiries[p.id]?.let { " · " + expiryText(it) } ?: ""
                            ToggleRow(p.name, (if (locked) tr("Locked · ") else "") + (if (inUse) tr("In use · {}", p.kind.label) else p.kind.label + tr(" · OK to switch")) + until, inUse) {
                                if (!inUse) onSwitchProvider(p.id)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            if (saved.size < Profiles.MAX) Choice(tr("Add a Provider"), selected = true, onClick = onAddProvider)
                            else Body(tr("Up to {} providers can be saved. Remove one to add another.", Profiles.MAX))
                        }
                    }
                    Page.PORTAL -> PortalPage(repo, onReload)
                    Page.REFRESH -> {
                        val s = repo.settings
                        Body(tr("Fetches this provider's channels, movies and series again by themselves, so new ones show up. It runs quietly while the home screen is showing (or as Hew7 TV opens), never while you watch, and keeps the current lists if the provider doesn't answer."))
                        AutoRefresh.entries.forEach { o ->
                            ToggleRow(o.label, if (s.autoRefresh == o) tr("Chosen") else "", s.autoRefresh == o) { s.autoRefresh = o; version++ }
                        }
                        Body(tr("Each provider keeps its own choice. The TV guide refreshes every 12 hours either way."))
                        if (version < 0) Unit // reads version, so the page redraws after a change
                    }
                    Page.THEME -> {
                        fun choose(t: ThemeChoice) {
                            theme = t
                            repo.settings.themeChoice = t
                            Appearance.apply(t, Appearance.hew7 ?: Hew7Status.Unavailable)
                            version++
                        }
                        val time = DateFormat.getTimeInstance(DateFormat.SHORT)
                        val today = when (val d = Appearance.today()) {
                            is SunDay.Times -> tr("Light ") + time.format(Date(d.sunrise)) + " to " + time.format(Date(d.sunset)) + " today"
                            SunDay.AlwaysUp -> tr("Light all day today")
                            SunDay.AlwaysDown -> tr("Dark all day today")
                            null -> tr("Light by day, dark at night")
                        }
                        ToggleRow(tr("Automatic"), today, theme == ThemeChoice.AUTO) { choose(ThemeChoice.AUTO) }
                        ToggleRow(tr("Light"), "", theme == ThemeChoice.LIGHT) { choose(ThemeChoice.LIGHT) }
                        ToggleRow(tr("Dark"), "", theme == ThemeChoice.DARK) { choose(ThemeChoice.DARK) }
                        // Only offered when the Hew7 launcher is there to follow.
                        if (Appearance.hew7 is Hew7Status.Ok || theme == ThemeChoice.HEW7) {
                            ToggleRow(tr("Match Hew7"), tr("Follows the Hew7 launcher's light or dark"), theme == ThemeChoice.HEW7) { choose(ThemeChoice.HEW7) }
                        }
                        Body(tr("Automatic follows sunrise and sunset where your {}'s time zone is (its own setting): nothing about your location is looked up or sent. It changes within a few minutes of each, and the background follows.", Device.noun))
                        if (version < 0) Unit // reads version, so the page redraws after a change
                    }
                    Page.FONT -> {
                        val s = repo.settings
                        Body(tr("The font for every screen. Hew7 TV uses the font chosen in Hew7 whenever the Hew7 launcher is there."))
                        Appearance.FONTS.forEach { f ->
                            val chosen = (s.fontChoice ?: "MANROPE") == f
                            ToggleRow(Appearance.fontLabel(f), if (chosen) tr("Chosen") else "", chosen, font = Appearance.family(f)) {
                                s.fontChoice = f.takeIf { it != "MANROPE" }
                                Appearance.chosenFont = s.fontChoice
                                version++
                            }
                        }
                        if (version < 0) Unit // reads version, so the page redraws after a change
                    }
                    Page.BACKGROUND -> {
                        val s = repo.settings
                        fun choose(choice: String) { s.backgroundChoice = choice; Backdrop.choiceVersion++; version++ }
                        Body(tr("Soft backgrounds behind the screens, easier on the eyes than a plain one. Each has a light and a dark version that follows the theme. Changes show behind this panel straight away."))
                        // Automatic turns through the designs only; Plain is a choice of its own, set apart below.
                        val designs = BackdropStyle.entries.filter { it != BackdropStyle.PLAIN }
                        ToggleRow(tr("Automatic"), designs.joinToString(", ") { it.label } + tr(" in turn"), s.backgroundChoice == Backdrop.AUTO) { choose(Backdrop.AUTO) }
                        if (s.backgroundChoice == Backdrop.AUTO) {
                            Kicker(tr("How Often"))
                            BackdropInterval.entries.forEach { i ->
                                ToggleRow(i.label, "", s.backgroundInterval == i) { s.backgroundInterval = i; Backdrop.choiceVersion++; version++ }
                            }
                        }
                        Kicker(tr("Designs"))
                        designs.forEach { b -> ToggleRow(b.label, "", s.backgroundChoice == b.name) { choose(b.name) } }
                        Kicker(tr("No Design"))
                        ToggleRow(BackdropStyle.PLAIN.label, tr("A plain colour that follows the theme"), s.backgroundChoice == BackdropStyle.PLAIN.name) { choose(BackdropStyle.PLAIN.name) }
                        if (version < 0) Unit // reads version, so the page redraws after a change
                    }
                    Page.LOCK -> LockPage(repo, version, requestPin, onListsChanged, refresh = { version++; refocus = Page.LOCK }, toggled = { version++ })
                    Page.HIDE -> {
                        Body(tr("Hidden groups disappear from the lists, the home screen and search. Nothing is deleted; show them again here at any time."))
                        // Channels hidden one by one (OK held on a channel → Hide): OK shows one again.
                        val hiddenChannels by androidx.compose.runtime.produceState(emptyList<dev.hew7.tv.data.LiveChannel>(), version) { value = repo.hiddenChannelList() }
                        if (hiddenChannels.isNotEmpty()) {
                            Kicker(tr("Hidden Channels"))
                            hiddenChannels.forEach { c ->
                                ToggleRow(c.name, tr("Hidden · OK to show"), true) {
                                    repo.setChannelHidden(c.id, false)
                                    onListsChanged()
                                    version++
                                }
                            }
                            Kicker(tr("Groups"))
                        }
                        GroupToggles(repo, version, onLabel = tr("Hidden"), offLabel = tr("Shown"), isOn = { k -> k in repo.settings.hidden() }) { kind, g, on ->
                            repo.settings.setHidden(kind, g.id, on)
                            onListsChanged()
                            version++
                        }
                    }
                    Page.AV -> {
                        val s = repo.settings
                        Body(tr("How Dolby and DTS sound leaves the TV. Changes apply from the next video you start."))
                        AudioOutput.entries.forEach { o ->
                            ToggleRow(o.label, if (audioOutputOf(s) == o) tr("Chosen") else "", audioOutputOf(s) == o) { s.audioOutput = o.name; version++ }
                        }
                        Body(audioOutputOf(s).detail)
                        if (version < 0) Unit // reads version, so the page redraws after a change
                    }
                    Page.SUBS -> {
                        val s = repo.settings
                        Body(tr("Pick audio and subtitles while watching with ▼ (Options). Your last choice is used for the next videos that offer that language."))
                        ToggleRow(tr("Preferred Audio"), s.audioLanguage?.let { StreamQuality.languageName(it) } ?: tr("Any"), s.audioLanguage != null) {}
                        ToggleRow(tr("Preferred Subtitles"), s.subtitleLanguage?.let { StreamQuality.languageName(it) ?: tr("On") } ?: tr("Off"), s.subtitleLanguage != null) {}
                        Choice(tr("Forget Language Choices"), selected = false) { s.audioLanguage = null; s.subtitleLanguage = null; version++ }
                        Choice(tr("Subtitle Appearance…"), selected = true) { go(Page.SUB_LOOK) }
                        if (version < 0) Unit // reads version, so the page redraws after a change
                    }
                    Page.SUB_LOOK -> {
                        val s = repo.settings
                        var look by remember { mutableStateOf(SubtitleLook.parse(s.subtitleLook)) }
                        var size by remember { mutableStateOf(SubtitleSize.of(s.subtitleSize)) }
                        fun use(l: SubtitleLook) { look = l; SubtitleAppearance.look = l; s.subtitleLook = l.encode() }
                        // A live preview, over a picture-like background, changing with every choice.
                        Box(
                            Modifier.fillMaxWidth().height(92.dp).clip(RoundedCornerShape(13.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF2E3D5C), Color(0xFF6B5A7E), Color(0xFFB08A5E)))),
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            SubtitleCue(tr("This is how subtitles will look"), size, Modifier.padding(bottom = 12.dp), look)
                        }
                        LookRow(tr("Size"), SubtitleSize.entries, size, { it.label }) { size = it; s.subtitleSize = it.name }
                        LookRow(tr("Font"), SubtitleFont.entries, look.font, { it.label }) { use(look.copy(font = it)) }
                        LookRow(tr("Text Colour"), SubtitleColor.entries, look.color, { it.label }) { use(look.copy(color = it)) }
                        LookRow(tr("Background"), SubtitleBackground.entries, look.background, { it.label }) { use(look.copy(background = it)) }
                        if (look.background != SubtitleBackground.NONE) LookRow(tr("Corners"), SubtitleCorners.entries, look.corners, { it.label }) { use(look.copy(corners = it)) }
                        LookRow(tr("Text Edge"), SubtitleEdge.entries, look.edge, { it.label }) { use(look.copy(edge = it)) }
                        LookRow(tr("Position"), SubtitlePosition.entries, look.position, { it.label }) { use(look.copy(position = it)) }
                        Choice(tr("Reset to Default"), selected = false) { use(SubtitleLook()); size = SubtitleSize.MEDIUM; s.subtitleSize = SubtitleSize.MEDIUM.name }
                        Body(tr("Applies to every video on this {}. Picture subtitles (DVD, Blu-ray) keep their own look.", Device.noun))
                    }
                    Page.BACKUP -> BackupPage(repo, requestPin, onRestored = { onListsChanged(); version++ })
                    Page.RECORDINGS -> {
                        RecordingsPage(onPlay)
                        // Always something for the remote to land on (an empty list has nothing else on a TV).
                        Choice(tr("Back to Settings"), selected = false) { go(Page.GRID) }
                    }
                    Page.LANGUAGE -> {
                        val s = repo.settings
                        Body(tr("The language for Hew7 TV's screens. Channel names, films and the TV guide stay as your provider sends them."))
                        ToggleRow(tr("Same as This {}", Device.noun.replaceFirstChar { it.uppercase() }), languageName(""), s.language.isEmpty()) {
                            s.language = ""; dev.hew7.tv.i18n.I18n.use(""); version++
                        }
                        dev.hew7.tv.i18n.I18n.languages.forEach { l ->
                            ToggleRow(l.name, tr(l.english), s.language == l.code) { s.language = l.code; dev.hew7.tv.i18n.I18n.use(l.code); version++ }
                        }
                        if (version < 0) Unit // reads version, so the page redraws after a change
                    }
                    Page.START -> {
                        val s = repo.settings
                        Body(tr("Where Hew7 TV opens. Last Channel starts playing the channel you watched last, as a TV does when it's switched on."))
                        StartScreen.entries.forEach { o ->
                            ToggleRow(o.label, o.detail, s.startScreen == o) { s.startScreen = o; version++ }
                        }
                        if (version < 0) Unit // reads version, so the page redraws after a change
                    }
                    Page.ABOUT -> {
                        Text(tr("Hew7 TV {}", AppInfo.versionName), color = Tokens.Text, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                        // The credit GPL-3.0 copies must keep (ADDITIONAL-TERMS.md): names and address stay untranslated.
                        Body("By Hew7 Studio · github.com/Hew7-Studio/Hew7-TV")
                        Body(tr("An open-source TV player (GPL-3.0). It contains no channels: it plays only what your own provider offers."))
                        Body(tr("Hew7 Studio provides, hosts and checks no streams, playlists or providers, and is not responsible for anything played with this app. Watch only what you have the right to watch."))
                        Body(tr("No ads, tracking or analytics. Hew7 TV connects only to your provider and the image addresses your provider lists."))
                        Body(tr(Device.loginProtection) + tr(" The parental PIN is stored only as a salted hash."))
                        Body(tr(Device.decoderNotice))
                        Body(
                            when (val h = Appearance.hew7) {
                                is Hew7Status.Ok -> h.appearance.font.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }.let { font ->
                                    if (h.appearance.dark) tr("Hew7 is dark right now, in {}.", font) else tr("Hew7 is light right now, in {}.", font)
                                }
                                Hew7Status.NotTrusted -> tr("An app calling itself Hew7 isn't signed by Hew7, so it's ignored.")
                                else -> if (Device.isTv) tr("Hew7 (1.0.2 or newer) isn't on this TV, so Hew7 TV uses its own light theme and Manrope.")
                                else tr("Hew7 is a launcher for Android TVs, so here Hew7 TV uses its own theme and Manrope.")
                            },
                        )
                        // Something focusable, so the page can take focus and Back works as everywhere else.
                        Choice(tr("Back to Settings"), selected = true) { go(Page.GRID) }
                    }
                    Page.GRID -> Unit
                }
            }
        }
        if (page != Page.GRID) {
            Spacer(Modifier.height(8.dp))
            KeyHints("OK" to "Change", "Back" to "Settings")
        }
    }
}

private fun audioOutputOf(s: AppSettings) = AudioOutput.entries.firstOrNull { it.name == s.audioOutput } ?: AudioOutput.AUTO

private class Tile(val page: Page?, val label: String, val icon: ImageVector, val value: String, val onClick: () -> Unit)

/** A canvas settings tile: icon, name and the current value; dark when focused. */
@Composable
private fun SettingTile(t: Tile, modifier: Modifier) {
    Surface(
        onClick = t.onClick,
        modifier = modifier.height(50.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(13.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface2,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            LineIcon(t.icon, 17.dp)
            Column(Modifier.weight(1f)) {
                Text(t.label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.value, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(0.72f))
            }
        }
    }
}

@Composable
private fun ColumnScope.LockPage(
    repo: ProviderRepository,
    version: Int,
    requestPin: (PinMode, String, () -> Unit) -> Unit,
    onListsChanged: () -> Unit,
    refresh: () -> Unit,
    toggled: () -> Unit,
) {
    val s = repo.settings
    when {
        !s.hasPin -> {
            Body(tr("Set a 4-digit PIN, then choose groups to lock. Locked groups stay visible but need the PIN to open, and their content is left out of All, the home screen and search."))
            Choice(tr("Set Up a PIN"), selected = true) {
                requestPin(PinMode.CREATE, tr("You'll need it to open locked groups and to change these settings.")) {
                    repo.unlocked = true
                    refresh()
                }
            }
        }
        !repo.unlocked -> {
            Body(tr("Parental lock is on. Enter the PIN to change it or the locked groups."))
            Choice(tr("Enter PIN"), selected = true) {
                requestPin(PinMode.VERIFY, tr("To change parental lock settings.")) {
                    repo.unlocked = true
                    onListsChanged()
                    refresh()
                }
            }
        }
        else -> {
            Body(tr("Parental lock is on. The TV is unlocked until you leave Hew7 TV or press Lock now."))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Choice(tr("Lock Now"), selected = true) { repo.unlocked = false; onListsChanged(); refresh() }
                Choice(tr("Change PIN"), selected = false) {
                    requestPin(PinMode.CREATE, tr("Choose a new PIN.")) { refresh() }
                }
                Choice(tr("Turn Off"), selected = false) { s.clearPin(); onListsChanged(); refresh() }
            }
            GroupToggles(repo, version, onLabel = tr("Locked"), offLabel = tr("Not locked"), isOn = { k -> k in s.locked() }) { kind, g, on ->
                s.setLocked(kind, g.id, on)
                onListsChanged()
                toggled()
            }
        }
    }
}

/** Live / Movies / Series choices over a list of groups, each with an on/off label. */
@Composable
internal fun ColumnScope.GroupToggles(
    repo: ProviderRepository,
    version: Int,
    onLabel: String,
    offLabel: String,
    isOn: (String) -> Boolean,
    onToggle: (ContentKind, LiveGroup, Boolean) -> Unit,
) {
    var kind by remember { mutableStateOf(ContentKind.LIVE) }
    var groups by remember { mutableStateOf<List<LiveGroup>>(emptyList()) }
    LaunchedEffect(kind) { groups = repo.settingsGroups(kind) }
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Choice(Sections.label(Tab.LIVE), selected = kind == ContentKind.LIVE) { kind = ContentKind.LIVE }
        Choice(Sections.label(Tab.MOVIES), selected = kind == ContentKind.MOVIE) { kind = ContentKind.MOVIE }
        Choice(tr("Series"), selected = kind == ContentKind.SERIES) { kind = ContentKind.SERIES }
    }
    if (groups.isEmpty()) Body(tr("No groups here."))
    val groupList = rememberLazyListState()
    LazyColumn(state = groupList, verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth().weight(1f).dragScroll(groupList)) {
        items(groups, key = { it.id }) { g ->
            // Reading version makes rows refresh after a toggle.
            val on = version >= 0 && isOn(AppSettings.groupKey(kind, g.id))
            ToggleRow(g.name, if (on) onLabel else offLabel, on) { onToggle(kind, g, !on) }
        }
    }
}

@Composable
internal fun ToggleRow(label: String, state: String, on: Boolean, font: FontFamily? = null, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(36.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(11.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (on) Tokens.Surface2 else Color.Transparent,
            contentColor = if (on) Tokens.Text else Tokens.Muted,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 11.5.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold, style = LocalTextStyle.current.let { if (font != null) it.copy(fontFamily = font) else it }, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(state, fontSize = 9.5.sp, modifier = Modifier.alpha(0.7f))
        }
    }
}

@Composable
internal fun Body(text: String) = Text(text, color = Tokens.Muted, fontSize = 11.sp, lineHeight = 15.sp)

/** One part of the subtitle look: its name, then its choices in a row (scrolling if they don't all fit). */
@Composable
private fun <T> LookRow(label: String, choices: List<T>, chosen: T, name: (T) -> String, pick: (T) -> Unit) {
    Kicker(label)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        choices.forEach { c -> Choice(name(c), selected = c == chosen) { pick(c) } }
    }
}

@Composable
internal fun Choice(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(32.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Tokens.Surface2 else Tokens.Surface,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
    ) {
        // Given a width (a grid, a full-width button), the text sits in its middle.
        Box((if (modifier == Modifier) Modifier else Modifier.fillMaxWidth()).padding(horizontal = 14.dp).height(32.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 11.5.sp, fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Backup & Restore: every provider (with its login) and the viewer's choices in one file, sealed with
 * a password of the viewer's (BackupFile); never the parental PIN, which is also asked before a
 * restore. Passwords live only in this page while it's open, and are cleared once used.
 */
@Composable
private fun ColumnScope.BackupPage(repo: ProviderRepository, requestPin: (PinMode, String, () -> Unit) -> Unit, onRestored: () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<ByteArray?>(null) }
    var pickedName by remember { mutableStateOf("") }
    var restorePassword by remember { mutableStateOf("") }
    val min = dev.hew7.tv.data.BackupFile.MIN_PASSWORD

    Body(tr("Keeps your providers (with their logins), lists, favourites and settings in one file you can bring back on this or another device. It's encrypted with a password you choose: without it the file can't be read. Playlist files picked on this {} and the parental PIN aren't included.", Device.noun))
    Kicker(tr("Make a Backup"))
    TvTextField(password, { password = it }, tr("Password (at least {} characters)", min), KeyboardType.Password, 64, secret = true)
    TvTextField(again, { again = it }, tr("The same password again"), KeyboardType.Password, 64, secret = true)
    Choice(if (busy) tr("Working…") else tr("Save Backup…"), selected = true) {
        when {
            busy -> Unit
            password.length < min -> note = tr("Use a password of at least {} characters.", min)
            password != again -> note = tr("The two passwords don't match.")
            else -> scope.launch {
                busy = true
                note = runCatching {
                    val chars = password.toCharArray()
                    val data = try { repo.makeBackup(chars) } finally { chars.fill('\u0000') }
                    val saved = Device.saveBackupFile?.invoke("Hew7 TV backup.hew7backup", data) == true
                    if (saved) tr("Backup saved. Keep the password safe: it can't be recovered.") else tr("Not saved.")
                }.getOrElse { tr("The backup couldn't be made.") }
                password = ""; again = ""
                busy = false
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Kicker(tr("Restore"))
    if (picked == null) {
        Choice(tr("Choose a Backup File…"), selected = true) {
            scope.launch {
                val file = Device.pickBackupFile?.invoke() ?: return@launch
                val bytes = runCatching {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        file.open().use { src -> okio.Buffer().also { b -> while (src.read(b, 64 * 1024) > 0) if (b.size > dev.hew7.tv.data.BackupFile.MAX_BYTES) error("too big") }.readByteArray() }
                    }
                }.getOrNull()
                if (bytes == null) note = tr("That file can't be read, or is too big to be a backup.") else { picked = bytes; pickedName = file.name.take(60) }
            }
        }
    } else {
        Body(tr("File: {}", pickedName))
        TvTextField(restorePassword, { restorePassword = it }, tr("The backup's password"), KeyboardType.Password, 64, secret = true)
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Choice(if (busy) tr("Working…") else tr("Restore"), selected = true) {
                val data = picked ?: return@Choice
                if (busy) return@Choice
                val run = {
                    scope.launch {
                        busy = true
                        val chars = restorePassword.toCharArray()
                        val added = try { repo.restoreBackup(data, chars) } finally { chars.fill('\u0000') }
                        restorePassword = ""
                        busy = false
                        note = if (added == null) tr("Wrong password, or not a Hew7 TV backup.") else {
                            picked = null
                            // The restored look and choices, applied now.
                            val st = repo.settings
                            Appearance.apply(st.themeChoice, Appearance.hew7 ?: Hew7Status.Unavailable)
                            Appearance.chosenFont = st.fontChoice
                            Backdrop.choiceVersion++
                            Motion.update(st.animations)
                            dev.hew7.tv.player.SubtitleAppearance.look = dev.hew7.tv.player.SubtitleLook.parse(st.subtitleLook)
                            dev.hew7.tv.i18n.I18n.use(st.language)
                            onRestored()
                            tr("Restored. {} added; settings are back.", if (added == 1) tr("1 provider was") else tr("{} providers were", added))
                        }
                    }
                    Unit
                }
                // A backup can't be used to get around parental lock.
                if (repo.settings.hasPin) requestPin(PinMode.VERIFY, tr("To restore a backup.")) { run() } else run()
            }
            Choice(tr("Cancel"), selected = false) { picked = null; restorePassword = "" }
        }
    }
    note?.let { Text(it, color = Tokens.Accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) }
}

/** How Settings names a language choice ("" follows the device). */
private fun languageName(code: String): String =
    if (code.isEmpty()) tr("Automatic") + " · " + dev.hew7.tv.i18n.I18n.languages.first { it.code == dev.hew7.tv.i18n.I18n.code }.name
    else dev.hew7.tv.i18n.I18n.languages.firstOrNull { it.code == code }?.name ?: "English"

/**
 * Recordings (where this system can record): each one's state, and Play, Stop, Cancel or Delete.
 * Deleting a recorded file asks once more first, as it can't be undone.
 */
@Composable
private fun ColumnScope.RecordingsPage(onPlay: (PlayItem) -> Unit) {
    val recorder = Recordings.offered ?: return
    var confirm by remember { mutableStateOf<String?>(null) }
    Body(tr("Record from the player's Options, or press R on a programme in the TV guide. Recording happens while Hew7 TV is open. Some providers allow only one stream at a time, so watching another channel can stop a recording."))
    Kicker(tr("Saved In"))
    Text(recorder.folderName, color = Tokens.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    if (recorder.canOpenFolder) Choice(tr("Open Folder"), selected = false) { recorder.openFolder() }
    Spacer(Modifier.height(6.dp))
    val list = recorder.items
    if (list.isEmpty()) Body(tr("Nothing recorded yet."))
    list.forEach { r ->
        val stateText = when (r.state) {
            Recording.State.SCHEDULED -> if (r.download) tr("Waiting to download") else tr("Scheduled")
            Recording.State.RECORDING -> if (!r.download) "● " + tr("Recording")
                else if (r.total > 0) tr("Downloading {}%", (r.bytes * 100 / r.total).coerceIn(0, 99)) else tr("Downloading") + " · " + sizeText(r.bytes)
            Recording.State.DONE -> sizeText(r.bytes)
            Recording.State.FAILED -> if (r.download) tr("Couldn't download") else tr("Couldn't record")
        }
        // A recording shows its channel and times; a download what it is (the episode).
        val whenText = if (r.download) null else java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT).format(java.util.Date(r.start * 1000)) +
            " " + dev.hew7.tv.ui.GuideFormat.time(r.start) + "–" + dev.hew7.tv.ui.GuideFormat.time(r.stop)
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(r.title, color = Tokens.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(r.channelName.takeIf { it.isNotEmpty() }, whenText, stateText).joinToString("  ·  "),
                color = if (r.state == Recording.State.RECORDING) Tokens.Accent else Tokens.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                if (r.canPlay) Choice(tr("Play"), selected = true) {
                    onPlay(PlayItem("r:" + r.id, ContentKind.MOVIE, r.id, null, r.title, r.channelName, null, StreamLocator.Recorded(r.id)))
                }
                if (r.state == Recording.State.RECORDING) Choice(tr("Stop"), selected = false) { recorder.stop(r.id) }
                when {
                    r.state == Recording.State.SCHEDULED -> Choice(tr("Cancel"), selected = false) { recorder.delete(r.id) }
                    r.state == Recording.State.RECORDING -> Unit
                    confirm == r.id -> Choice(tr("Delete the File"), selected = true) { recorder.delete(r.id); confirm = null }
                    else -> Choice(tr("Delete"), selected = false) { confirm = r.id }
                }
            }
        }
    }
}

/** 1.4 GB, 620 MB. */
private fun sizeText(bytes: Long): String =
    if (bytes >= 1_000_000_000) String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1e9) else "${(bytes / 1_000_000).coerceAtLeast(1)} MB"

/** "Until 12 Dec 2026 (5 days)", or "Expired" once the date has passed. */
internal fun expiryText(at: Long): String {
    val left = at * 1000 - System.currentTimeMillis()
    if (left <= 0) return tr("Expired")
    val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at * 1000))
    val days = left / 86_400_000L
    return if (days <= 30) tr("Until {} ({} days)", date, days) else tr("Until {}", date)
}
