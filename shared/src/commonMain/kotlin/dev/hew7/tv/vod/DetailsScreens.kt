package dev.hew7.tv.vod

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.Device
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.screenBackground
import dev.hew7.tv.ui.Clock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import coil3.ImageLoader
import coil3.compose.AsyncImage
import dev.hew7.tv.core.provider.ContentKind
import dev.hew7.tv.core.provider.Details
import dev.hew7.tv.core.provider.Episode
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.provider.SeriesDetails
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.VodItem
import dev.hew7.tv.data.WatchProgress
import dev.hew7.tv.player.PanelButton
import dev.hew7.tv.player.PlayItem
import dev.hew7.tv.player.clock
import dev.hew7.tv.ui.ProgressLine
import dev.hew7.tv.ui.Tokens
import kotlinx.coroutines.CancellationException

import dev.hew7.tv.core.provider.VersionPicker
import dev.hew7.tv.settings.Choice
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.SidePanel
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color

/**
 * A film: poster and details beside a tinted backdrop, its badges (picture quality from its versions'
 * names, and its genres), the main button with Watch Later, Download and ⋯ (Play from Start, Remove
 * from Continue Watching), then More like this from its category. [onPlay] gets the item and where
 * to start; [onOpen] opens another title.
 */
@Composable
fun MovieDetailsScreen(repo: ProviderRepository, item: VodItem, images: ImageLoader, onOpen: (VodItem) -> Unit = {}, onPlay: (PlayItem, Long) -> Unit) {
    var details by remember { mutableStateOf<Details?>(null) }
    var failed by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<WatchProgress?>(null) }
    var progressLoaded by remember { mutableStateOf(false) }
    // The versions this film comes in (a portal lists several for some), shown when there's more than one.
    var versions by remember { mutableStateOf<List<String>>(emptyList()) }
    var similar by remember { mutableStateOf<List<VodItem>>(emptyList()) }
    var menuOpen by remember { mutableStateOf(false) }
    // Down in More Like This, the header folds to its title and buttons, as a series' does.
    var browsing by remember { mutableStateOf(false) }
    var seen by remember(item.id) { mutableStateOf(item.id in repo.watchedFilms()) }
    val first = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val play = PlayItem("m:${item.id}", item.kind, item.id, null, item.name, item.year, item.image, item.locator ?: return)

    LaunchedEffect(item.id) {
        progress = repo.progress(play.key)
        progressLoaded = true
        versions = repo.versions(play.locator).map { it.label }
        similar = moreLikeThis(repo, item)
        try {
            details = repo.movieDetails(item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProviderException) {
            failed = true
        }
    }
    DetailsFrame(
        item.name, details, item, images, failed,
        facts = listOfNotNull(details?.year ?: item.year, (details?.rating ?: item.rating)?.let { "★ $it" }, details?.duration),
        badges = qualityBadges(listOf(item.name) + versions),
        people = true,
        compact = browsing,
        actions = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val p = progress
                if (p != null) PanelButton("▶ " + tr("Resume") + " " + clock(p.positionMs), Modifier.focusRequester(first)) { onPlay(play, p.positionMs) }
                else PanelButton("▶ " + tr("Play"), Modifier.focusRequester(first)) { onPlay(play, 0) }
                WatchLaterButton(repo, item)
                DownloadButton(play)
                PanelButton("⋯", Modifier) { menuOpen = true }
            }
            progress?.let { ProgressLine(it.fraction, Tokens.Surface2, Tokens.Accent, Modifier.width(180.dp)) }
            // Smart Auto picks the best one; Options in the player lists them to choose from.
            if (versions.size > 1) Text(tr("Comes in {} versions: ", versions.size) + versions.joinToString(" · ") + tr(" · Auto picks the best"),
                color = Tokens.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        below = { Box(Modifier.onFocusChanged { browsing = it.hasFocus }) { MoreLikeThis(similar, images, onOpen) } },
    )
    if (menuOpen) MorePanel({ menuOpen = false }) {
        PanelButton(if (seen) tr("Mark as Not Watched") else tr("Mark as Watched"), Modifier.fillMaxWidth()) {
            menuOpen = false
            val now = !seen
            seen = now
            scope.launch {
                repo.markFilmWatched(item.id, now)
                if (now) progress = null
                runCatching { first.requestFocus() }
            }
        }
        if (progress != null) {
            PanelButton(tr("Play from Start"), Modifier.fillMaxWidth()) { menuOpen = false; onPlay(play, 0) }
            PanelButton(tr("Remove from Continue Watching"), Modifier.fillMaxWidth()) {
                menuOpen = false
                scope.launch { repo.forgetWatching(item.kind, item.id); progress = null; runCatching { first.requestFocus() } }
            }
        }
    }
    LaunchedEffect(progressLoaded) { if (progressLoaded) runCatching { first.requestFocus() } }
}

/**
 * A series: the same header as a film's, with the main button going on where the viewer is (or at
 * the first episode not yet seen), Watch Later, Download season and ⋯ (Mark season as watched, Remove
 * from Continue Watching); then the seasons, a small sort control, and the chosen season's episodes.
 */
@Composable
fun SeriesDetailsScreen(repo: ProviderRepository, item: VodItem, images: ImageLoader, onPlay: (List<PlayItem>, Int, Long) -> Unit) {
    var series by remember { mutableStateOf<SeriesDetails?>(null) }
    var failed by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Map<String, WatchProgress>>(emptyMap()) }
    var watched by remember { mutableStateOf(repo.watchedEpisodes(item.id)) }
    var season by remember { mutableIntStateOf(0) }
    val episodeFocus = remember { mutableMapOf<Int, FocusRequester>() }
    val listState = rememberLazyListState()
    var focusTarget by remember { mutableStateOf<Int?>(null) }
    var newestFirst by remember { mutableStateOf(repo.settings.newestEpisodesFirst) }
    var menuOpen by remember { mutableStateOf(false) }
    var sortOpen by remember { mutableStateOf(false) }
    val sortButton = remember { FocusRequester() }
    // Down in the seasons and episodes, the header folds to its title and buttons: more episodes fit.
    var browsing by remember { mutableStateOf(false) }
    val playButton = remember { FocusRequester() }

    LaunchedEffect(item.id) {
        progress = repo.seriesProgress(item.id)
        try {
            val s = repo.seriesDetails(item)
            series = s
            // Open where the viewer left off: the season and episode watched most recently.
            val latest = progress.values.maxByOrNull { it.updatedAt }?.episodeId
            val at = s?.seasons?.indexOfFirst { se -> se.episodes.any { it.id == latest } } ?: -1
            season = at.coerceAtLeast(0)
            val inSeason = s?.seasons?.getOrNull(season)?.episodes.orEmpty().let { if (newestFirst) it.reversed() else it }
            // A series not started yet opens on its Play button, with the whole header in view.
            if (latest == null) { kotlinx.coroutines.delay(50); runCatching { playButton.requestFocus() } }
            else focusTarget = inSeason.indexOfFirst { it.id == latest }.coerceAtLeast(0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProviderException) {
            failed = true
        }
    }

    val all = series?.seasons.orEmpty()
    val playlist = remember(series) {
        all.flatMap { se -> se.episodes.map { ep -> playItem(item, se.number, ep) } }
    }
    val shown = all.getOrNull(season)
    val scope = rememberCoroutineScope()
    val episodeCount = all.sumOf { it.episodes.size }

    DetailsFrame(
        item.name, series?.details, item, images, failed,
        facts = listOfNotNull(
            series?.details?.year ?: item.year,
            (series?.details?.rating ?: item.rating)?.let { "★ $it" },
            if (all.isEmpty()) null else (if (all.size == 1) tr("1 season") else tr("{} seasons", all.size)) + " · " +
                (if (episodeCount == 1) tr("1 episode") else tr("{} episodes", episodeCount)),
        ),
        badges = qualityBadges(listOf(item.name)),
        people = false,
        compact = browsing,
        actions = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // The main button, as on a film's page: go on with the episode watched last, else the first not yet seen.
                val last = progress.values.maxByOrNull { it.updatedAt }
                val resumeAt = last?.let { w -> playlist.indexOfFirst { it.episodeId == w.episodeId } }?.takeIf { it >= 0 }
                val nextAt = playlist.indexOfFirst { it.key !in watched }.takeIf { it >= 0 } ?: 0
                if (resumeAt != null) PanelButton("▶ " + tr("Resume {}", episodeName(playlist[resumeAt])), Modifier.focusRequester(playButton)) { onPlay(playlist, resumeAt, last.positionMs) }
                else if (playlist.isNotEmpty()) PanelButton("▶ " + tr("Play {}", episodeName(playlist[nextAt])), Modifier.focusRequester(playButton)) { onPlay(playlist, nextAt, 0) }
                WatchLaterButton(repo, item)
                // Where this device can save files: the season shown, queued two at a time.
                val recorder = dev.hew7.tv.record.Recordings.offered
                if (recorder != null && shown != null && shown.episodes.isNotEmpty()) {
                    val items = shown.episodes.map { playItem(item, shown.number, it) }
                    val saved = items.count { dev.hew7.tv.record.Recordings.downloadOf(it.key) != null }
                    PanelButton(if (saved == items.size) "✓ ⤓" else "⤓", Modifier) { items.forEach { recorder.download(it) } }
                }
                if (shown != null && shown.episodes.isNotEmpty()) PanelButton("⋯", Modifier) { menuOpen = true }
            }
        },
        below = { Column(Modifier.onFocusChanged { browsing = it.hasFocus }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (all.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                // Room around the pills for their grow on focus, so none is cut off.
                val seasons = rememberLazyListState()
                LazyRow(state = seasons, modifier = Modifier.weight(1f).dragScroll(seasons, vertical = false), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)) {
                    itemsIndexed(all) { i, se ->
                        SeasonPill(se.name, selected = i == season, Modifier.onFocusChanged { if (it.isFocused && season != i) season = i })
                    }
                }
                // Which way the episodes are listed (remembered for every series); they always play in order.
                if (all.any { it.episodes.size > 1 }) SortPill(if (newestFirst) tr("Newest first") else tr("Oldest first"), Modifier.focusRequester(sortButton)) { sortOpen = true }
            }
            val episodes = shown?.episodes.orEmpty().let { if (newestFirst) it.reversed() else it }
            LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(vertical = 2.dp), modifier = Modifier.fillMaxWidth().fillMaxHeight().dragScroll(listState)) {
                itemsIndexed(episodes, key = { _, e -> e.id }) { i, ep ->
                    val fr = remember { FocusRequester() }
                    DisposableEffect(i, fr) {
                        episodeFocus[i] = fr
                        onDispose { if (episodeFocus[i] === fr) episodeFocus.remove(i) }
                    }
                    val p = progress[ep.id]
                    val key = playItem(item, shown?.number ?: 0, ep).key
                    EpisodeRow(ep, p, key in watched && p == null, images, Modifier.focusRequester(fr)) {
                        val at = playlist.indexOfFirst { it.episodeId == ep.id }
                        if (at >= 0) onPlay(playlist, at, p?.positionMs ?: 0)
                    }
                }
            }
            if (series != null && all.isEmpty()) Text(tr("No episodes yet."), color = Tokens.Muted, fontSize = 15.sp)
        } },
    )

    if (menuOpen && shown != null) MorePanel({ menuOpen = false }) {
        val keys = shown.episodes.map { playItem(item, shown.number, it).key }
        val allSeen = keys.all { it in watched }
        PanelButton(if (allSeen) tr("Mark {} as Not Watched", shown.name) else tr("Mark {} as Watched", shown.name), Modifier.fillMaxWidth()) {
            menuOpen = false
            scope.launch {
                repo.markWatched(item.id, keys, !allSeen)
                watched = repo.watchedEpisodes(item.id)
                progress = repo.seriesProgress(item.id)
            }
        }
        if (progress.isNotEmpty()) PanelButton(tr("Remove from Continue Watching"), Modifier.fillMaxWidth()) {
            menuOpen = false
            scope.launch { repo.forgetWatching(item.kind, item.id); progress = emptyMap() }
        }
    }
    if (sortOpen) MorePanel({ sortOpen = false; runCatching { sortButton.requestFocus() } }, title = tr("Sort Episodes")) {
        for ((label, newest) in listOf(tr("Oldest first") to false, tr("Newest first") to true)) {
            Choice((if (newest == newestFirst) "✓  " else "") + label, selected = newest == newestFirst, Modifier.fillMaxWidth()) {
                newestFirst = newest
                repo.settings.newestEpisodesFirst = newest
                sortOpen = false
                runCatching { sortButton.requestFocus() }
            }
        }
    }

    LaunchedEffect(focusTarget, season) {
        val t = focusTarget ?: return@LaunchedEffect
        listState.scrollToItem(t)
        // The row can take a few frames to appear (just back from the player): keep trying for a second.
        for (attempt in 0 until 60) {
            val row = episodeFocus[t]
            if (row != null && runCatching { row.requestFocus() }.isSuccess) break
            kotlinx.coroutines.delay(16)
        }
        focusTarget = null
    }
}

/** "S2 · E4" from an episode's subtitle ("S2 · E4 · Title"). */
private fun episodeName(p: PlayItem): String = p.subtitle.orEmpty().split(" · ").take(2).joinToString(" · ")

private fun playItem(series: VodItem, season: Int, ep: Episode) = PlayItem(
    key = "e:${series.id}:${ep.id}",
    kind = ContentKind.SERIES,
    itemId = series.id,
    episodeId = ep.id,
    title = series.name,
    subtitle = "S${season} · E${ep.number ?: "?"} · ${ep.title}",
    image = series.image,
    locator = ep.stream,
)

/** Up to a dozen other titles from [item]'s own category (so nothing from a hidden or locked one). */
private suspend fun moreLikeThis(repo: ProviderRepository, item: VodItem): List<VodItem> {
    val group = item.groupId ?: return emptyList()
    if (!repo.isVisible(item.kind, group)) return emptyList()
    return runCatching { repo.vodItems(item.kind, group, SIMILAR + 1) }.getOrDefault(emptyList()).filter { it.id != item.id }.take(SIMILAR)
}

/** Picture badges a title's (or its versions') names promise: 4K, FHD, HD, HDR. */
private fun qualityBadges(names: List<String>): List<String> {
    val hints = names.map(VersionPicker::hints)
    val best = hints.mapNotNull { it.height }.maxOrNull()
    return listOfNotNull(
        when {
            best == null -> null
            best >= 2160 -> "4K"
            best >= 1080 -> "FHD"
            best >= 720 -> "HD"
            else -> "SD"
        },
        "HDR".takeIf { hints.any { it.hdr } },
    )
}

@Composable
private fun DetailsFrame(
    name: String,
    details: Details?,
    item: VodItem,
    images: ImageLoader,
    failed: Boolean,
    facts: List<String>,
    badges: List<String>,
    people: Boolean,
    compact: Boolean = false,
    actions: @Composable () -> Unit,
    below: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize().screenBackground()) {
        // The backdrop (or the poster), tinted down so the text stays easy to read: no blur, so a budget TV stays smooth.
        (details?.backdrop ?: details?.poster ?: item.image)?.let {
            AsyncImage(model = it, imageLoader = images, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().alpha(0.3f))
        }
        Box(Modifier.fillMaxSize().background(Tokens.Bg.copy(alpha = 0.72f)))
        // The time, top right, above the page's own content.
        Clock(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 56.dp))
        // On a PC the page starts a little lower, clear of the ← in the top-left corner.
        Column(Modifier.fillMaxSize().padding(start = 56.dp, end = 56.dp, top = if (Device.hasSystemBack) 28.dp else 52.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                if (!compact) Poster(name, details?.poster ?: item.image, images, Modifier.width(150.dp).height(225.dp).clip(RoundedCornerShape(12.dp)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)) {
                    Text(name, color = Tokens.Text, fontSize = if (compact) 24.sp else 30.sp, fontWeight = FontWeight.ExtraBold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
                    if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), color = Tokens.Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    val genres = details?.genre?.split(',', '/', '|')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty().take(3)
                    if (!compact && (badges.isNotEmpty() || genres.isNotEmpty())) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        badges.forEach { Badge(it, outlined = true) }
                        genres.forEach { Badge(it, outlined = false) }
                    }
                    if (!compact) details?.plot?.let { Text(it, color = Tokens.Text, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                    if (people && !compact) {
                        val who = listOfNotNull(details?.cast?.let { tr("Cast: {}", it) }, details?.director?.let { tr("Director: {}", it) })
                        if (who.isNotEmpty()) Text(who.joinToString("  ·  "), color = Tokens.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (failed && !compact) Text(tr("More details couldn't be loaded from your provider."), color = Tokens.Muted, fontSize = 12.sp)
                    if (!compact) Spacer(Modifier.height(2.dp))
                    actions()
                }
            }
            below()
        }
    }
}

/** A small label: picture quality (outlined) or a genre (filled). */
@Composable
private fun Badge(text: String, outlined: Boolean) {
    val shape = RoundedCornerShape(5.dp)
    Box(
        (if (outlined) Modifier.border(1.dp, Tokens.Muted, shape) else Modifier.background(Tokens.Surface2, shape)).padding(horizontal = 7.dp, vertical = 2.dp),
    ) { Text(text, color = Tokens.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
}

/** "More like this": other titles from the same category, a row of posters. */
@Composable
private fun MoreLikeThis(items: List<VodItem>, images: ImageLoader, onOpen: (VodItem) -> Unit) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("More Like This"), color = Tokens.Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        val state = rememberLazyListState()
        LazyRow(state = state, modifier = Modifier.dragScroll(state, vertical = false), horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
            itemsIndexed(items, key = { _, m -> m.id }) { _, m -> PosterCard(m, images, Modifier.width(96.dp)) { onOpen(m) } }
        }
    }
}

/** The ⋯ menu (and the sort choice): a side panel, Back closes it. */
@Composable
private fun MorePanel(onClose: () -> Unit, title: String = tr("More"), content: @Composable () -> Unit) {
    BackHandler(onBack = onClose)
    val first = remember { FocusRequester() }
    SidePanel(title, onDismiss = onClose) {
        Column(Modifier.focusRequester(first), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun SeasonPill(text: String, selected: Boolean, modifier: Modifier) {
    Surface(
        onClick = {},
        modifier = modifier.height(36.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Tokens.Surface2 else Tokens.Surface,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Box(Modifier.padding(horizontal = 16.dp).height(36.dp), contentAlignment = Alignment.Center) {
            Text(text, fontSize = 13.sp, fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}

/** The quiet sort control at the end of the seasons row: "⇅ Oldest first ▾". */
@Composable
private fun SortPill(text: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(32.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = Tokens.Muted,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Box(Modifier.border(1.dp, Tokens.Surface2, RoundedCornerShape(50)).padding(horizontal = 12.dp).height(32.dp), contentAlignment = Alignment.Center) {
            Text("⇅  $text  ▾", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun EpisodeRow(ep: Episode, progress: WatchProgress?, seen: Boolean, images: ImageLoader, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            // The episode's own picture where the provider gives one; a plain tile otherwise.
            Box(Modifier.size(width = 76.dp, height = 43.dp).clip(RoundedCornerShape(8.dp)).background(Tokens.Surface2)) {
                ep.image?.let { AsyncImage(model = it, imageLoader = images, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(listOfNotNull(ep.number?.toString(), ep.title).joinToString("  ·  "), fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ep.plot?.let { Text(it, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(0.7f)) }
                progress?.let { ProgressLine(it.fraction, Tokens.Surface2, Tokens.Accent, Modifier.width(160.dp), height = 3.dp) }
            }
            val right = when {
                progress != null -> tr("Resume ") + clock(progress.positionMs)
                seen -> "✓ " + tr("Watched")
                else -> ep.durationSeconds?.let { "${(it + 59) / 60} min" }
            }
            right?.let { Text(it, fontSize = 12.sp, modifier = Modifier.alpha(0.8f)) }
        }
    }
}

/** Saves the film or series for later (a row on Home), or takes it off that list. */
@Composable
private fun WatchLaterButton(repo: ProviderRepository, item: VodItem) {
    var saved by remember(item.id) { mutableStateOf(repo.isWatchLater(item)) }
    PanelButton(if (saved) "✓ " + tr("In Watch Later") else "+ " + tr("Watch Later"), Modifier) {
        saved = !saved
        repo.setWatchLater(item, saved)
    }
}

/**
 * Download, where this device can save films: an icon until it starts, then how it's going; once
 * saved it plays from Recordings & Downloads (and works without the provider).
 */
@Composable
private fun DownloadButton(play: PlayItem) {
    val recorder = dev.hew7.tv.record.Recordings.offered ?: return
    val d = dev.hew7.tv.record.Recordings.downloadOf(play.key)
    val label = when (d?.state) {
        null, dev.hew7.tv.record.Recording.State.FAILED -> "⤓"
        dev.hew7.tv.record.Recording.State.SCHEDULED -> tr("Waiting to download")
        dev.hew7.tv.record.Recording.State.RECORDING -> if (d.total > 0) tr("Downloading {}%", (d.bytes * 100 / d.total).coerceIn(0, 99)) else tr("Downloading")
        dev.hew7.tv.record.Recording.State.DONE -> "✓ " + tr("Downloaded")
    }
    PanelButton(label, Modifier) { if (d == null) recorder.download(play) }
}

private const val SIMILAR = 12
