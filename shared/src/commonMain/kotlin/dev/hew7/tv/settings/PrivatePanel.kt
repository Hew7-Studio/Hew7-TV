package dev.hew7.tv.settings

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.PinCheck
import dev.hew7.tv.data.PrivateSpaces
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.Profiles
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.BackHandler
import dev.hew7.tv.ui.ConfirmDialog
import dev.hew7.tv.ui.KeyHints
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.PinMode
import dev.hew7.tv.ui.PinTarget
import dev.hew7.tv.ui.SidePanel
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.target
import kotlinx.coroutines.launch

private enum class PrivatePage(private val labelEn: String) {
    MAIN("Private Space"), MOVE("Move Providers"), HIDE("Hide Groups Privately"), LOCK("Lock Groups Privately"),
    CHANNELS("Private Channels"), PROVIDER_LOCKS("Lock Providers");

    val label: String get() = tr(labelEn)
}

/**
 * The private space's menu, shown only after its code was typed in Search. Its providers, moving
 * providers in and out, private hiding and locking of groups and channels, locking providers, the
 * lock PIN, the code, and closing or deleting the space. Back leaves the space open until the app
 * leaves the screen or [onCloseSpace].
 */
@Composable
fun PrivatePanel(
    repo: ProviderRepository,
    onClose: () -> Unit,
    onSwitchProvider: (String) -> Unit,
    onAddProvider: () -> Unit,
    onCloseSpace: () -> Unit,
    requestPin: (PinMode, String, PinTarget, () -> Unit) -> Unit,
    onListsChanged: () -> Unit,
) {
    var page by remember { mutableStateOf(PrivatePage.MAIN) }
    var version by remember { mutableIntStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val lockPin = repo.settings.lockPin

    fun go(p: PrivatePage) { page = p; version++ }
    fun changed() { version++; onListsChanged() }

    /** Runs [then] once a lock PIN exists, asking for a new one first if needed. */
    fun withLockPin(then: () -> Unit) {
        if (lockPin.isSet) then() else requestPin(PinMode.CREATE, tr("The lock PIN opens what you lock privately. It's separate from the parental PIN."), lockPin.target()) { version++; then() }
    }

    LaunchedEffect(page, version) { runCatching { focus.requestFocus() } }
    // Back, or a tap outside the panel, goes back one page; from the first page it closes the menu.
    fun back() { if (page == PrivatePage.MAIN) onClose() else go(PrivatePage.MAIN) }
    BackHandler(onBack = ::back)

    SidePanel(page.label, onDismiss = ::back) {
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth().weight(1f).focusRequester(focus).focusGroup()
                // The group pages scroll their own list.
                .then(if (page == PrivatePage.HIDE || page == PrivatePage.LOCK) Modifier else Modifier.verticalScroll(scroll).dragScroll(scroll)),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            if (version < 0) Unit // reads version, so the page redraws after a change
            when (page) {
                PrivatePage.MAIN -> {
                    val mine = repo.privateProviders()
                    val current = repo.currentProfile()
                    Kicker(tr("Private providers · {} of {}", mine.size, PrivateSpaces.MAX_PROVIDERS))
                    if (mine.isEmpty()) Body(tr("None yet. Add one, or move a saved provider here."))
                    mine.forEach { p ->
                        val inUse = p.id == current
                        ToggleRow(p.name, if (inUse) tr("In use · {}", p.kind.label) else p.kind.label + tr(" · OK to switch"), inUse) {
                            if (!inUse) onSwitchProvider(p.id)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        if (mine.size < PrivateSpaces.MAX_PROVIDERS) Choice(tr("Add a Private Provider"), selected = true, onClick = onAddProvider)
                        Choice(tr("Move Providers"), selected = false) { go(PrivatePage.MOVE) }
                    }
                    Kicker(tr("For the provider in use"))
                    ToggleRow(tr("Hide Groups Privately"), tr("{} hidden", repo.privateChoices().hiddenGroups.size), false) { go(PrivatePage.HIDE) }
                    ToggleRow(tr("Lock Groups Privately"), tr("{} locked", repo.privateChoices().lockedGroups.size), false) { withLockPin { go(PrivatePage.LOCK) } }
                    ToggleRow(tr("Private Channels"), tr("Hide or lock a channel from its menu in Live TV"), false) { go(PrivatePage.CHANNELS) }
                    Kicker(tr("Locks"))
                    ToggleRow(tr("Lock Providers"), tr("{} locked", repo.privateSpaces.lockedProviders().size), false) { withLockPin { go(PrivatePage.PROVIDER_LOCKS) } }
                    ToggleRow(if (lockPin.isSet) tr("Change Lock PIN") else tr("Set a Lock PIN"), if (lockPin.isSet) tr("On") else tr("Off"), lockPin.isSet) {
                        requestPin(PinMode.CREATE, tr("The lock PIN opens what you lock privately. It's separate from the parental PIN."), lockPin.target()) { version++ }
                    }
                    if (lockPin.isSet) ToggleRow(tr("Remove Lock PIN"), tr("Private locks stop applying"), false) {
                        requestPin(PinMode.VERIFY, tr("To remove the lock PIN."), lockPin.target()) { lockPin.clear(); changed() }
                    }
                    Kicker(tr("This private space"))
                    ToggleRow(tr("Change Code"), tr("Type it in Search to open this space"), false) {
                        requestPin(PinMode.CREATE, tr("The new 6-digit code for this private space."),
                            PinTarget(PrivateSpaces.MAX_CODE, { PinCheck.Ok }, { repo.changePrivateCode(it) }, { null }, word = "code", minLength = PrivateSpaces.MIN_CODE)) { version++ }
                    }
                    ToggleRow(tr("Delete This Private Space"), tr("Removes it with its providers"), false) { confirmDelete = true }
                    Body(tr("Leaving Hew7 TV closes this space. To open it again, type its code in Search. Backups made while it's open include its providers."))
                    Choice(tr("Close Private Space"), selected = true, onClick = onCloseSpace)
                }
                PrivatePage.MOVE -> {
                    val mine = repo.privateProviders()
                    Body(tr("A provider moved here shows only while this space is open. The first provider you set up stays in the normal list."))
                    repo.profiles.all().filter { it.id != Profiles.FIRST }.forEach { p ->
                        ToggleRow(p.name, tr("Normal · OK to make private"), false) {
                            if (mine.size < PrivateSpaces.MAX_PROVIDERS) { repo.setProviderPrivate(p.id, true); changed() }
                        }
                    }
                    mine.forEach { p ->
                        ToggleRow(p.name, tr("Private · OK to move back"), true) {
                            if (!repo.profiles.isFull()) { repo.setProviderPrivate(p.id, false); changed() }
                        }
                    }
                }
                PrivatePage.HIDE -> {
                    Body(tr("Hidden groups disappear everywhere, with no sign they're hidden, until this space opens again. Parental Lock's lists don't show them either."))
                    GroupToggles(repo, version, onLabel = tr("Hidden"), offLabel = tr("Shown"), isOn = { k -> k in repo.privateChoices().hiddenGroups }) { kind, g, on ->
                        repo.setGroupPrivate(kind, g.id, hide = on)
                        changed()
                    }
                }
                PrivatePage.LOCK -> {
                    Body(tr("Locked groups stay in the lists but need the lock PIN to open."))
                    GroupToggles(repo, version, onLabel = tr("Locked"), offLabel = tr("Open"), isOn = { k -> k in repo.privateChoices().lockedGroups }) { kind, g, on ->
                        repo.setGroupPrivate(kind, g.id, lock = on)
                        changed()
                    }
                }
                PrivatePage.CHANNELS -> {
                    var list by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
                    LaunchedEffect(version) { list = repo.privateChannels() }
                    Body(tr("While this space is open, a channel's menu in Live TV (hold OK) can hide or lock it privately. OK here undoes it."))
                    val mine = repo.privateChoices()
                    if (list.isEmpty()) Body(tr("No channels hidden or locked privately."))
                    list.forEach { c ->
                        val state = listOfNotNull(tr("Hidden").takeIf { c.id in mine.hiddenChannels }, tr("Locked").takeIf { c.id in mine.lockedChannels }).joinToString(" · ")
                        ToggleRow(c.name, state, true) { repo.setChannelPrivate(c.id, hide = false, lock = false); changed() }
                    }
                }
                PrivatePage.PROVIDER_LOCKS -> {
                    Body(tr("A locked provider stays in the list but needs the lock PIN to switch to it. One provider always stays unlocked."))
                    val locked = repo.privateSpaces.lockedProviders()
                    val all = repo.profiles.all()
                    all.forEach { p ->
                        val on = p.id in locked
                        ToggleRow(p.name, if (on) tr("Locked") else tr("Open"), on) {
                            // At least one provider stays open, so Hew7 TV always has one to start on.
                            if (on || all.count { it.id !in locked } > 1) { repo.privateSpaces.setProviderLocked(p.id, !on); changed() }
                        }
                    }
                }
            }
        }
        KeyHints("OK" to "Change", "Back" to if (page == PrivatePage.MAIN) "Close" else "Back")
    }

    if (confirmDelete) ConfirmDialog(
        tr("Delete this private space?"),
        tr("Its providers are removed from this device with their lists and history. This can't be undone."),
        confirm = tr("Delete"), cancel = tr("Keep"),
        onConfirm = { confirmDelete = false; scope.launch { repo.deletePrivateSpace(); onCloseSpace() } },
        onCancel = { confirmDelete = false },
    )
}
