package dev.hew7.tv.home

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.Sections
import dev.hew7.tv.ui.Tab
import androidx.compose.foundation.lazy.rememberLazyListState
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import coil3.ImageLoader
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.SearchResults
import dev.hew7.tv.data.VodItem
import dev.hew7.tv.live.Logo
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.KeyHints
import dev.hew7.tv.ui.SidePanel
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.ui.TvTextField
import androidx.compose.ui.text.input.KeyboardType
import dev.hew7.tv.ui.Device
import dev.hew7.tv.vod.Poster
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Search by name across live channels, movies and series, as the canvas's side panel. Hidden and
 * locked groups are left out. The query lives only in this panel: it isn't saved or sent anywhere.
 */
@Composable
fun SearchPanel(
    repo: ProviderRepository,
    images: ImageLoader,
    onClose: () -> Unit,
    onOpen: (VodItem) -> Unit,
    onWatch: (List<LiveChannel>, Int) -> Unit,
    onCode: (String) -> Unit = {},
    onNewSpace: () -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var fieldFocused by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val focus = LocalFocusManager.current

    LaunchedEffect(query) {
        delay(300)
        val q = query.trim()
        // A private space's word or code searches like any other text; nothing shows unless a space opens.
        if (q == dev.hew7.tv.data.PrivateSpaces.NEW_SPACE_WORD) onNewSpace()
        else if (dev.hew7.tv.data.PrivateSpaces.isValidCode(q) || dev.hew7.tv.data.AppSettings.adultWordIn(q) != null) onCode(q)
        results = if (q.length >= 2) repo.search(query) else null
    }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    BackHandler(onBack = onClose)

    SidePanel(tr("Search"), onDismiss = onClose) {
        Text(tr("Channels, movies and series"), color = Tokens.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(7.dp))
        TvTextField(
            value = query,
            onChange = { query = it },
            hint = tr("Press OK to type a name…"),
            type = KeyboardType.Text,
            maxLength = 60,
            height = 42.dp,
            fontSize = 15.sp,
            focusRequester = field,
        )
        // Voice search, where the system has voice input: what was said becomes the search.
        Device.listen?.let { listen ->
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            Spacer(Modifier.height(6.dp))
            dev.hew7.tv.player.PanelButton("🎤 " + tr("Say a name"), Modifier.fillMaxWidth()) {
                scope.launch { listen()?.let { said -> dev.hew7.tv.core.security.cleanText(said, 60)?.let { query = it } } }
            }
        }
        val r = results
        val results = rememberLazyListState()
        LazyColumn(
            state = results,
            contentPadding = PaddingValues(top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.fillMaxWidth().weight(1f).dragScroll(results),
        ) {
            when {
                query.trim().length < 2 -> item { Hint(tr("Type at least two letters.")) }
                r == null -> Unit
                r.isEmpty -> item { Hint(tr("Nothing found for “{}”.", query.trim())) }
                else -> {
                    if (r.channels.isNotEmpty()) {
                        item("chk") { Heading(tr("Channels")) }
                        items(r.channels, key = { "c" + it.id }) { c ->
                            ResultRow(c.name, c.number?.toString(), { Logo(c, images, 26.dp) }) { onWatch(r.channels, r.channels.indexOf(c)) }
                        }
                    }
                    if (r.movies.isNotEmpty()) {
                        item("mvk") { Heading(Sections.label(Tab.MOVIES)) }
                        items(r.movies, key = { "m" + it.id }) { m ->
                            ResultRow(m.name, m.year, { Poster("", m.image, images, Modifier.size(width = 18.dp, height = 26.dp)) }) { onOpen(m) }
                        }
                    }
                    if (r.series.isNotEmpty()) {
                        item("sek") { Heading(tr("Series")) }
                        items(r.series, key = { "s" + it.id }) { s ->
                            ResultRow(s.name, s.year, { Poster("", s.image, images, Modifier.size(width = 18.dp, height = 26.dp)) }) { onOpen(s) }
                        }
                    }
                }
            }
        }
        KeyHints("OK" to "Type or open", "Back" to "Close")
    }
}

@Composable
private fun Hint(text: String) = Text(text, color = Tokens.Muted, fontSize = 11.sp)

@Composable
private fun Heading(text: String) = Box(Modifier.padding(top = 8.dp, bottom = 3.dp, start = 4.dp)) { Kicker(text) }

@Composable
private fun ResultRow(name: String, detail: String?, thumb: @Composable () -> Unit, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(38.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(11.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus,
            focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            thumb()
            Text(name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (detail != null) Text(detail, fontSize = 10.sp, modifier = Modifier.alpha(0.6f))
        }
    }
}
