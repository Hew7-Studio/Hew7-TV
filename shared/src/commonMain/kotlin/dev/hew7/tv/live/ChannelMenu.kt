package dev.hew7.tv.live

import dev.hew7.tv.i18n.tr
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.data.AppSettings
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.KeyHints
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.SidePanel
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.ui.TvTextField
import kotlinx.coroutines.delay

private enum class MenuPage { MAIN, LISTS, NEW_LIST, RENAME }

/**
 * What can be done with a channel, opened by holding OK on it (or the remote's Menu key, a finger
 * held, a right-click): favourite it, put it in one of the viewer's own lists, move it within
 * Favourites or a list, or hide it. Lists are made and named here too. Back goes back a page, then
 * closes; nothing here leaves the device.
 */
@Composable
fun ChannelMenu(vm: LiveViewModel, channel: LiveChannel, onClose: () -> Unit) {
    var page by remember { mutableStateOf(MenuPage.MAIN) }
    val first = remember { FocusRequester() }
    LaunchedEffect(page) {
        delay(60)
        runCatching { first.requestFocus() }
    }
    BackHandler { if (page == MenuPage.MAIN) onClose() else page = MenuPage.MAIN }
    val list = vm.shownList
    // Focus stays in the menu while it's open: on a phone, closing the keyboard after typing a name
    // can drop focus onto the list behind; it's put back here.
    val area = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var hadFocus by remember { mutableStateOf(false) }

    SidePanel(channel.name, onDismiss = onClose) {
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                .focusRequester(area)
                .onFocusChanged {
                    if (it.hasFocus) hadFocus = true
                    else if (hadFocus) scope.launch { delay(80); runCatching { first.requestFocus() } }
                }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            when (page) {
                MenuPage.MAIN -> {
                    val favourite = channel.id in vm.favouriteIds
                    Row(if (favourite) tr("♥  Remove from Favourites") else tr("♥  Add to Favourites"), Modifier.focusRequester(first)) {
                        vm.toggleFavourite(channel)
                        onClose()
                    }
                    Row(tr("Add to a List…"), detail = vm.lists.filter { l -> channel.id in l.channels }.joinToString { it.name }.ifEmpty { null }) {
                        page = MenuPage.LISTS
                    }
                    if (vm.canMove) {
                        Row(tr("Move Up")) { vm.move(channel, -1); onClose() }
                        Row(tr("Move Down")) { vm.move(channel, +1); onClose() }
                    }
                    if (list != null) Row(tr("Remove from “{}”", list.name)) { vm.setInList(list.id, channel, false); onClose() }
                    Row(tr("Hide This Channel"), detail = tr("Show it again in Settings → Hide Groups")) { vm.hide(channel); onClose() }
                    // Only while a private space is open: otherwise nothing about private hiding shows.
                    if (vm.repo.openSpace != null) {
                        val mine = vm.repo.privateChoices()
                        val hidden = channel.id in mine.hiddenChannels
                        val locked = channel.id in mine.lockedChannels
                        Row(if (hidden) tr("Don't Hide Privately") else tr("Hide Privately"), detail = tr("Gone everywhere once the private space closes")) {
                            vm.repo.setChannelPrivate(channel.id, hide = !hidden); onClose()
                        }
                        Row(if (locked) tr("Don't Lock Privately") else tr("Lock Privately"), detail = tr("Needs the lock PIN to play")) {
                            vm.repo.setChannelPrivate(channel.id, lock = !locked); onClose()
                        }
                    }
                    if (list != null) {
                        Spacer(Modifier.height(6.dp))
                        Kicker(tr("This list: {}", list.name))
                        Row(tr("Rename List…")) { page = MenuPage.RENAME }
                        Row(tr("Delete List"), detail = tr("The channels stay; only the list goes")) { vm.deleteList(list.id); onClose() }
                    }
                }
                MenuPage.LISTS -> {
                    if (vm.lists.isEmpty()) Text(tr("No lists yet. Make one for the channels you watch together."), color = Tokens.Muted, fontSize = 11.sp)
                    vm.lists.forEachIndexed { i, l ->
                        val inIt = channel.id in l.channels
                        Row(l.name, Modifier.then(if (i == 0) Modifier.focusRequester(first) else Modifier), detail = if (inIt) tr("✓ In this list") else null) {
                            vm.setInList(l.id, channel, !inIt)
                            onClose()
                        }
                    }
                    if (vm.lists.size < AppSettings.MAX_LISTS) {
                        Row(tr("＋  New List…"), Modifier.then(if (vm.lists.isEmpty()) Modifier.focusRequester(first) else Modifier)) { page = MenuPage.NEW_LIST }
                    } else {
                        Text(tr("Up to {} lists. Delete one to make another.", AppSettings.MAX_LISTS), color = Tokens.Muted, fontSize = 11.sp)
                    }
                }
                MenuPage.NEW_LIST, MenuPage.RENAME -> NameEntry(
                    start = if (page == MenuPage.RENAME) list?.name.orEmpty() else "",
                    focus = first,
                    save = if (page == MenuPage.RENAME) tr("Rename") else tr("Make List"),
                ) { name ->
                    val ok = if (page == MenuPage.RENAME) list?.let { vm.renameList(it.id, name); true } ?: false else vm.newList(name, channel)
                    if (ok) onClose()
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        KeyHints("OK" to "Choose", "Back" to if (page == MenuPage.MAIN) "Close" else "Back")
    }
}

/** A list name: typed, then saved; an empty name isn't taken. */
@Composable
private fun NameEntry(start: String, focus: FocusRequester, save: String, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    Text(tr("List name"), color = Tokens.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    TvTextField(
        value = name,
        onChange = { name = it },
        hint = tr("e.g. Sports, Kids, News…"),
        type = KeyboardType.Text,
        maxLength = AppSettings.MAX_LIST_NAME,
        height = 42.dp,
        fontSize = 15.sp,
        focusRequester = focus,
    )
    val clean = AppSettings.cleanListName(name)
    Row(save, detail = if (clean == null) tr("Type a name first") else null) { if (clean != null) onSave(clean) }
}

/** A choice in the menu: its name, and a line under it when there's more to say. */
@Composable
private fun Row(label: String, modifier: Modifier = Modifier, detail: String? = null, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(if (detail != null) 50.dp else 42.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(13.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Tokens.Surface2, contentColor = Tokens.Text,
            focusedContainerColor = Tokens.Focus, focusedContentColor = Tokens.OnFocus,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 13.dp), verticalArrangement = Arrangement.Center) {
            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
        }
    }
}
