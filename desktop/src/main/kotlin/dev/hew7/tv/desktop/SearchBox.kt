package dev.hew7.tv.desktop

import dev.hew7.tv.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.SearchResults
import dev.hew7.tv.ui.Sections
import dev.hew7.tv.ui.Tab
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.ui.WindowBar
import dev.hew7.tv.ui.glass
import kotlinx.coroutines.delay

/*
 * The search box in the PC window's bar. Only there: a TV or phone searches from its own top bar.
 */

/** Lets Ctrl+F reach the search box from anywhere in the window. */
internal object SearchBoxFocus {
    val requester = FocusRequester()
    /** True while the search box has the keyboard (the window's arrow-key handling stands aside). */
    @Volatile var active = false
}

/** One result in the drop-down: what it is, and what picking it does. */
private class Hit(val title: String, val detail: String?, val pick: () -> Unit)

/**
 * The search box in the middle of the bar. Typing two letters or more lists matching channels, films
 * and series under it (by the provider's own section names); ↑ ↓ choose, Enter or a click opens,
 * Esc clears. The query stays in this box: it isn't saved or sent anywhere.
 */
@Composable
internal fun SearchBox(repo: ProviderRepository, modifier: Modifier = Modifier) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    var focused by remember { mutableStateOf(false) }
    var showing by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(0) }
    var box by remember { mutableStateOf(IntRect.Zero) }
    LaunchedEffect(query) {
        delay(250)
        val q = query.trim()
        // A private space's word or code searches like any other text; nothing shows unless a space opens.
        if (q == dev.hew7.tv.data.PrivateSpaces.NEW_SPACE_WORD) WindowBar.newSpace()
        else if (dev.hew7.tv.data.PrivateSpaces.isValidCode(q) || dev.hew7.tv.data.AppSettings.adultWordIn(q) != null) WindowBar.code(q)
        results = if (q.length >= 2) repo.search(query) else null
        chosen = 0
    }
    // Leaving the box closes the list (a moment later, so a click on a result still lands).
    LaunchedEffect(focused) {
        if (focused) showing = true else { delay(200); showing = false }
    }
    fun clear() { query = ""; results = null }
    val hits = results?.let { r ->
        buildList {
            r.channels.forEachIndexed { i, c -> add(Sections.label(Tab.LIVE) to Hit(c.name, c.number?.toString()) { WindowBar.watch(r.channels, i) }) }
            r.movies.forEach { m -> add(Sections.label(Tab.MOVIES) to Hit(m.name, m.year) { WindowBar.open(m) }) }
            r.series.forEach { s -> add(Sections.label(Tab.SERIES) to Hit(s.name, s.year) { WindowBar.open(s) }) }
        }
    }.orEmpty()
    fun pick(i: Int) {
        val hit = hits.getOrNull(i)?.second ?: return
        clear()
        hit.pick()
    }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current

    Row(
        modifier.height(32.dp).background(Tokens.Text.copy(alpha = if (focused) 0.12f else 0.07f), RoundedCornerShape(8.dp))
            .onGloballyPositioned { val b = it.boundsInWindow(); box = IntRect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()) }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        dev.hew7.tv.ui.LineIcon(dev.hew7.tv.ui.Icons.search, 13.dp, Tokens.Muted)
        Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text(tr("Search channels, films and series"), color = Tokens.Muted, fontSize = 12.sp, maxLines = 1)
            BasicTextField(
                value = query,
                onValueChange = { query = it.take(60) },
                singleLine = true,
                textStyle = TextStyle(color = Tokens.Text, fontSize = 12.sp),
                cursorBrush = SolidColor(Tokens.Text),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth()
                    .focusRequester(SearchBoxFocus.requester)
                    .onFocusChanged { focused = it.isFocused; SearchBoxFocus.active = it.isFocused }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> { chosen = (chosen + 1).coerceAtMost((hits.size - 1).coerceAtLeast(0)); true }
                            Key.DirectionUp -> { chosen = (chosen - 1).coerceAtLeast(0); true }
                            Key.Enter, Key.NumPadEnter -> { pick(chosen); true }
                            Key.Escape -> { if (query.isEmpty()) focusManager.clearFocus() else clear(); true }
                            else -> false
                        }
                    },
            )
        }
    }

    if (showing && query.trim().length >= 2 && results != null) {
        Popup(popupPositionProvider = object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                IntOffset(box.left, box.bottom + 4)
        }) {
            Column(
                Modifier.width(with(LocalDensity.current) { box.width.toDp() }).heightIn(max = 420.dp)
                    .glass(RoundedCornerShape(10.dp), Tokens.GlassStrong)
                    .verticalScroll(rememberScrollState())
                    .padding(5.dp),
            ) {
                if (hits.isEmpty()) {
                    Text(tr("Nothing found for “{}”.", query.trim()), color = Tokens.Muted, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
                }
                var lastSection: String? = null
                hits.forEachIndexed { i, (section, hit) ->
                    if (section != lastSection) {
                        lastSection = section
                        Text(section.uppercase(), color = Tokens.Muted, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 8.dp, top = 6.dp, bottom = 2.dp))
                    }
                    val hover = remember { MutableInteractionSource() }
                    val hovered by hover.collectIsHoveredAsState()
                    LaunchedEffect(hovered) { if (hovered) chosen = i }
                    Row(
                        Modifier.fillMaxWidth().height(36.dp)
                            .background(if (i == chosen) Tokens.Surface2 else Color.Transparent, RoundedCornerShape(6.dp))
                            .hoverable(hover)
                            .pointerInput(hit) { detectTapGestures { pick(i) } }
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(hit.title, color = Tokens.Text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        hit.detail?.let { Text(it, color = Tokens.Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 8.dp)) }
                    }
                }
            }
        }
    }
}

