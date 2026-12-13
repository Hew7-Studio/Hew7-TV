package dev.hew7.tv.setup

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.Tab
import dev.hew7.tv.ui.Sections
import dev.hew7.tv.ui.dragScroll
import dev.hew7.tv.ui.Device
import dev.hew7.tv.ui.screenBackground
import dev.hew7.tv.ui.typingNow
import dev.hew7.tv.ui.glideOnMove
import dev.hew7.tv.ui.Motion
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import dev.hew7.tv.core.provider.stalker.StalkerMac
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.ui.ClickableSurfaceDefaults
import dev.hew7.tv.ui.Surface
import dev.hew7.tv.ui.Text
import dev.hew7.tv.core.provider.LoadStep
import dev.hew7.tv.core.provider.ProviderConfig
import dev.hew7.tv.core.security.Limits
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.data.GuideStatus
import dev.hew7.tv.ui.Brand
import dev.hew7.tv.ui.Clock
import dev.hew7.tv.data.PackageServers
import dev.hew7.tv.data.Profiles
import dev.hew7.tv.ui.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.hew7.tv.ui.Icons
import dev.hew7.tv.ui.RoundIconButton
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.LineIcon
import dev.hew7.tv.ui.SurfaceCard
import dev.hew7.tv.ui.TvTextField
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import dev.hew7.tv.ui.Border
import dev.hew7.tv.ui.PillButton
import dev.hew7.tv.ui.QrImage
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.data.SavedSummary
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

// Shorthands for the shared theme colours.
private val Bg get() = Tokens.Bg
private val SurfaceColor get() = Tokens.Surface
private val Surface2 get() = Tokens.Surface2
private val TextColor get() = Tokens.Text
private val Muted get() = Tokens.Muted
private val Accent get() = Tokens.Accent
private val Focus get() = Tokens.Focus
private val OnFocus get() = Tokens.OnFocus
private val Warn get() = Tokens.Warn

@Composable
fun SetupApp(vm: SetupViewModel, ready: @Composable (SavedSummary, ProviderError?) -> Unit) {
    Box(Modifier.fillMaxSize().screenBackground()) {
        when (val s = vm.screen) {
            SetupViewModel.Screen.Starting -> Unit
            is SetupViewModel.Screen.Setup ->
                if (s.consent != null) InsecureConsentScreen(s.consent, vm::acceptInsecure, vm::declineInsecure)
                else SetupScreen(vm, s.error)
            SetupViewModel.Screen.Loading -> LoadingScreen(vm)
            is SetupViewModel.Screen.Ready -> ready(s.summary, s.error)
        }
    }
}

/** The page every setup step sits on: the background with the brand header, cards on top. */
@Composable
private fun SetupPage(step: String, content: @Composable BoxScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(66.dp).padding(horizontal = 42.dp), verticalAlignment = Alignment.CenterVertically) {
            // On a PC, Back sits just left of the logo (never on top of it), as in the main top bar.
            dev.hew7.tv.ui.TopBarBackButton()
            Brand()
            Box(Modifier.weight(1f))
            Text(step, color = Muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Clock(Modifier.padding(start = 18.dp))
        }
        Box(Modifier.fillMaxWidth().weight(1f).padding(start = 42.dp, end = 42.dp, bottom = 24.dp)) { content() }
    }
}

@Composable
private fun SetupScreen(vm: SetupViewModel, error: ProviderError?) {
    val first = remember { FocusRequester() }
    SetupPage(tr("Set Up")) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
        // Living tiles: while typing, the privacy tile squeezes to a strip and the heading folds away.
        val privacyW = if (typingNow) 64.dp else (maxWidth - 15.dp) / 3
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            // Tight enough that the Connect button stays on screen with every font Hew7 offers.
            SurfaceCard(Modifier.weight(1f).fillMaxHeight()) {
                AnimatedVisibility(!typingNow, enter = expandVertically(Motion.spec(320)) + fadeIn(Motion.spec(240)), exit = shrinkVertically(Motion.spec(320)) + fadeOut(Motion.spec(180))) {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Kicker(tr("Set Up"))
                    Text(if (vm.canCancel) tr("Add or Change a Provider") else tr("Add Your TV Service"), color = TextColor, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                    Text(tr("Choose how your provider gave you access, then fill in their details."), color = Muted, fontSize = 11.5.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.padding(top = 4.dp)) {
                        val m = vm.mode
                        ChoiceTile(Icons.account, tr("Login"), tr("Server and login"), m == SetupViewModel.Mode.LOGIN, Modifier.weight(1f).focusRequester(first)) { vm.mode = SetupViewModel.Mode.LOGIN }
                        ChoiceTile(Icons.link, tr("Playlist Link"), tr("An M3U link"), m == SetupViewModel.Mode.PLAYLIST, Modifier.weight(1f)) { vm.mode = SetupViewModel.Mode.PLAYLIST }
                        ChoiceTile(Icons.guide, tr("Package"), tr("Up to 10 servers"), m == SetupViewModel.Mode.PACKAGE, Modifier.weight(1f)) { vm.mode = SetupViewModel.Mode.PACKAGE }
                        ChoiceTile(Icons.tv, tr("Portal"), tr("Portal and MAC"), m == SetupViewModel.Mode.PORTAL, Modifier.weight(1f)) { vm.mode = SetupViewModel.Mode.PORTAL }
                    }
                } }
                // Scrolls when a package has several servers; Connect stays in view below it.
                Column(Modifier.weight(1f).then(rememberScrollState().let { Modifier.verticalScroll(it).dragScroll(it) }), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    when (vm.mode) {
                        SetupViewModel.Mode.LOGIN -> {
                            Field(tr("Server Address"), vm.server, { vm.server = it }, "e.g. tv.example.com:8080", KeyboardType.Uri)
                            LoginRow(vm)
                        }
                        SetupViewModel.Mode.PLAYLIST ->
                        {
                            Field(tr("Playlist link (M3U)"), vm.playlist, { vm.playlist = it }, "https://…", KeyboardType.Uri, secret = true, hiddenAtFirst = false)
                            Text(tr("A link to a .csv list of playlists adds each one as its own provider."), color = Muted, fontSize = 11.sp)
                            // A file instead of a link, where this system has a file picker (many TVs don't).
                            if (dev.hew7.tv.ui.Device.pickPlaylistFile != null) {
                                PillButton(tr("Choose a Playlist File…"), vm::chooseFile, icon = Icons.plus)
                                Text(tr("An .m3u file from this {}, a USB stick or Downloads. Hew7 TV keeps its own copy; choose the file again to update it.", dev.hew7.tv.ui.Device.noun), color = Muted, fontSize = 11.sp)
                            }
                        }
                        SetupViewModel.Mode.PACKAGE -> {
                            Field(tr("Package Name"), vm.packageName, { vm.packageName = it.take(Profiles.MAX_NAME); vm.nameMissing = false }, tr("e.g. Home TV"), KeyboardType.Text)
                            if (vm.nameMissing) Text(tr("Give the package a name, so you can tell it apart in Settings."), color = Warn, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            vm.servers.forEachIndexed { i, s ->
                                Field(if (i == 0) tr("Main Server") else tr("Backup Server {}", i), s, { vm.servers[i] = it }, "e.g. tv.example.com:8080", KeyboardType.Uri)
                            }
                            if (vm.servers.size < PackageServers.MAX) PillButton(tr("Add Another Server"), vm::addServer, icon = Icons.plus)
                            LoginRow(vm, stacked = true)
                            Text(tr("The main server is used first. If it stops answering, the next one takes over, and Hew7 TV goes back to the main one when it's working again."), color = Muted, fontSize = 10.5.sp, lineHeight = 14.sp)
                        }
                        SetupViewModel.Mode.PORTAL -> {
                            Field(tr("Portal Address"), vm.portal, { vm.portal = it }, "e.g. http://portal.example.com/c/", KeyboardType.Uri)
                            Field(tr("MAC Address"), vm.mac, { vm.mac = it }, "00:1A:79:…", KeyboardType.Text, secret = true, hiddenAtFirst = false)
                            var details by remember { mutableStateOf(vm.serial.isNotEmpty() || vm.deviceId.isNotEmpty() || vm.deviceId2.isNotEmpty() || vm.signature.isNotEmpty()) }
                            val clipboard = LocalClipboardManager.current
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton(tr("Make One for Me"), vm::makeMac, icon = Icons.plus)
                                // To send the MAC to the provider (to register it) from this device.
                                if (StalkerMac.normalize(vm.mac) != null) PillButton(tr("Copy MAC"), { clipboard.setText(AnnotatedString(StalkerMac.normalize(vm.mac)!!)) })
                                PillButton(if (details) tr("Hide Device Details") else tr("Device Details"), { details = !details })
                            }
                            if (details) {
                                Text(tr("Only if your provider registered these with your MAC. Leave them empty and Hew7 TV makes them from the MAC."), color = Muted, fontSize = 10.5.sp, lineHeight = 14.sp)
                                // Letters and digits only: anything else is dropped as it's typed.
                                fun id(text: String) = text.filter { it.isLetterOrDigit() && it.code < 128 }.take(dev.hew7.tv.core.provider.stalker.StalkerIdentity.MAX)
                                Field(tr("Serial Number"), vm.serial, { vm.serial = id(it) }, tr("Optional"), KeyboardType.Text, secret = true, hiddenAtFirst = false)
                                Field(tr("Device ID"), vm.deviceId, { vm.deviceId = id(it) }, tr("Optional"), KeyboardType.Text, secret = true, hiddenAtFirst = false)
                                Field(tr("Device ID 2"), vm.deviceId2, { vm.deviceId2 = id(it) }, tr("Optional (often the same as Device ID)"), KeyboardType.Text, secret = true, hiddenAtFirst = false)
                                Field(tr("Signature"), vm.signature, { vm.signature = id(it) }, tr("Optional"), KeyboardType.Text, secret = true, hiddenAtFirst = false)
                            }
                            Text(
                                tr("Only for a portal address (it often ends in /c/). A server with a username and password, or an M3U ") +
                                    tr("link, needs no MAC: use Login or Playlist Link."),
                                color = Muted, fontSize = 10.5.sp, lineHeight = 14.sp,
                            )
                            Text(
                                tr("Use the MAC address your provider registered for you, or make one here, send it to them, and press ") +
                                    tr("Connect once they've registered it. It's made up for this portal, never this {}'s own, and ", Device.noun) +
                                    tr("stays the same until you change it. Keep a note of it: after reinstalling, or on another device, ") +
                                    tr("type the same one in rather than making a new one."),
                                color = Muted, fontSize = 10.5.sp, lineHeight = 14.sp,
                            )
                        }
                    }
                }
                if (error != null) {
                    val text = if (vm.mode == SetupViewModel.Mode.PORTAL && error == ProviderError.WRONG_LOGIN) {
                        tr("The portal doesn't know this MAC address. Check it, or ask your provider to register it.")
                    } else message(error)
                    Text(text, color = Warn, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
                if (vm.filledFromPhone) Text(tr("Filled in from your phone. Check the details and press Connect."), color = Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    PillButton(tr("Connect"), vm::connect, icon = Icons.play, rest = Accent, restText = Tokens.OnAccent)
                    if (vm.canCancel) PillButton(tr("Cancel"), vm::cancelSetup)
                }
            }
            // Two tiles on the right: the phone alternative to typing with the remote, then privacy.
            Column(Modifier.width(privacyW).glideOnMove().fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(15.dp)) {
                SurfaceCard(Modifier.fillMaxWidth().weight(1.15f).clipToBounds()) {
                    if (typingNow) {
                        Box(Modifier.size(28.dp).background(Surface2, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) { LineIcon(Icons.link, 14.dp, TextColor) }
                    } else {
                        PhoneSignInTile(vm.phoneAddress, vm.phoneUnavailable)
                    }
                }
                SurfaceCard(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                    if (typingNow) {
                        // Squeezed while typing: just the lock, so the form has the room.
                        Box(Modifier.size(28.dp).background(Surface2, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) { LineIcon(Icons.lock, 14.dp, TextColor) }
                    } else {
                        Kicker(tr("Private by Design"))
                        InfoRow(Icons.lock, tr("Your login is encrypted on this {} and never leaves it", Device.noun) + if (Device.isTv) tr(", not even in backups.") else ".")
                        InfoRow(Icons.tv, tr("A player only: no channels inside; it connects only to your provider."))
                        InfoRow(Icons.hide, tr("No ads, tracking or analytics."))
                    }
                }
            }
        } }
    }
    // The phone code is offered while this form is on screen, and not a moment longer. Meanwhile the
    // device stays awake: the viewer is typing on the phone, not touching the remote.
    DisposableEffect(Unit) {
        vm.startPhoneSignIn()
        Device.stayAwake(true)
        onDispose {
            vm.stopPhoneSignIn()
            Device.stayAwake(false)
        }
    }
    BackHandler(enabled = vm.canCancel) { vm.cancelSetup() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

/**
 * Signing in from a phone, beside the form: the QR code and the same address as text, for a phone on
 * the home Wi-Fi. Typing long addresses with a remote is the worst part of TV apps; a phone does it
 * better. The form fills in when the details arrive.
 */
@Composable
private fun PhoneSignInTile(address: String?, unavailable: Boolean) {
    Kicker(tr("Or Use Your Phone"))
    when {
        address != null -> {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                QrImage(address, 108.dp)
                Text(tr("Scan with a phone on the same Wi-Fi and fill in your details there. They appear here, ready for Connect."), color = Muted, fontSize = 10.5.sp, lineHeight = 14.sp, modifier = Modifier.weight(1f))
            }
            Text(address, color = TextColor, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(tr("Home network only, nothing via the internet. Each code works once."), color = Muted, fontSize = 9.5.sp, lineHeight = 13.sp)
        }
        unavailable -> Text(tr("Connect the {} to your home Wi-Fi or network to sign in from a phone.", Device.noun), color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
        else -> Text(tr("Getting a code ready…"), color = Muted, fontSize = 11.sp)
    }
}

/** Username and password: side by side for a login, one above the other in the longer package form. */
@Composable
private fun LoginRow(vm: SetupViewModel, stacked: Boolean = false) {
    val user = @Composable { Field(tr("Username"), vm.username, { vm.username = it }, tr("Your username"), KeyboardType.Text) }
    val pass = @Composable { Field(tr("Password"), vm.password, { vm.password = it }, tr("Your password"), KeyboardType.Password, secret = true) }
    if (stacked) {
        user()
        pass()
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Box(Modifier.weight(1f)) { user() }
            Box(Modifier.weight(1f)) { pass() }
        }
    }
}

/** A selectable tile on a card: icon, name and a line of detail, with a tick when chosen. */
@Composable
private fun ChoiceTile(icon: ImageVector, label: String, detail: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(13.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Surface2,
            contentColor = TextColor,
            focusedContainerColor = Focus,
            focusedContentColor = OnFocus,
        ),
        border = ClickableSurfaceDefaults.border(
            border = if (selected) Border(BorderStroke(1.5.dp, Accent), shape = RoundedCornerShape(13.dp)) else Border.None,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            LineIcon(icon, 17.dp)
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(detail, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(0.72f))
            }
            if (selected) {
                Box(Modifier.size(18.dp).background(Accent, CircleShape), contentAlignment = Alignment.Center) {
                    LineIcon(Icons.check, 11.dp, Tokens.OnAccent)
                }
            }
        }
    }
}

@Composable
private fun InfoRow(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
        Box(Modifier.size(28.dp).background(Surface2, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            LineIcon(icon, 14.dp, TextColor)
        }
        Text(text, color = Muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun InsecureConsentScreen(consent: SetupViewModel.InsecureConsent, onAccept: () -> Unit, onDecline: () -> Unit) {
    val first = remember { FocusRequester() }
    SetupPage(tr("Set Up")) {
        SurfaceCard(Modifier.align(Alignment.Center).width(560.dp)) {
            Kicker(tr("Check before you go on"), Warn)
            Text(tr("This connection isn't secure"), color = TextColor, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            Text(
                (if (consent.afterHttpsFailed) tr("Your provider didn't answer over an encrypted connection. ") else tr("This address doesn't use encryption (http). ")) +
                    tr("If you continue, ") +
                    (when (consent.config) {
                        is ProviderConfig.M3u -> tr("your playlist link (which usually contains your login)")
                        is ProviderConfig.Stalker -> tr("your MAC address (which works like a password)")
                        else -> tr("your username, password")
                    }) +
                    tr(" and what you watch are sent unprotected, so anyone on the network between this {} and the provider ", Device.noun) +
                    tr("could read them. Use it only if your provider offers nothing else."),
                color = Muted, fontSize = 12.sp, lineHeight = 17.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.padding(top = 6.dp)) {
                PillButton(tr("Go Back"), onDecline, Modifier.focusRequester(first))
                PillButton(tr("Continue Without Encryption"), onAccept)
            }
        }
    }
    // The safe choice has focus, so pressing OK by habit doesn't agree.
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun LoadingScreen(vm: SetupViewModel) {
    val p by vm.progress.collectAsState()
    val focus = remember { FocusRequester() }
    SetupPage(tr("Loading")) {
        SurfaceCard(Modifier.align(Alignment.Center).width(420.dp)) {
            Kicker(tr("Almost there"))
            Text(if (vm.loadingPortal) tr("Connecting to Your Portal") else tr("Loading Your TV Service"), color = TextColor, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            // Only the steps this kind of provider goes through: a playlist has no account or separate lists.
            // (The TV guide then loads in the background.)
            // A portal works like a MAG box: it signs in, lists its TV, and only names its other
            // sections; films and series then come a page at a time as they're opened.
            val steps = if (vm.loadingPortal) listOf(
                LoadStep.CHECKING_ACCOUNT to (if (p.step.ordinal > LoadStep.CHECKING_ACCOUNT.ordinal) tr("Login successful") else tr("Signing in as a MAG box")),
                LoadStep.LIVE to tr("The portal's sections and settings"),
                LoadStep.MOVIES to tr("Video Club and the rest"),
                LoadStep.SAVING to tr("Getting the menu ready"),
            ) else if (vm.loadingPlaylist) listOf(
                LoadStep.PLAYLIST to tr("Reading the playlist"),
                LoadStep.SAVING to tr("Saving"),
            ) else listOf(
                LoadStep.CHECKING_ACCOUNT to tr("Checking your account"),
                LoadStep.LIVE to tr("Live Channels"),
                LoadStep.MOVIES to tr("Movies"),
                LoadStep.SERIES to tr("Series"),
                LoadStep.SAVING to tr("Saving"),
            )
            Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                for ((step, label) in steps) {
                    val done = step.ordinal < p.step.ordinal
                    val now = step == p.step
                    Row(
                        Modifier.fillMaxWidth().height(34.dp).background(if (now) Surface2 else Color.Transparent, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Box(
                            Modifier.size(18.dp).background(if (done) Accent else Color.Transparent, CircleShape)
                                .border(1.5.dp, if (done) Accent else if (now) TextColor else Muted.copy(alpha = 0.5f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { if (done) LineIcon(Icons.check, 11.dp, Tokens.OnAccent) }
                        Text(label, color = if (done || now) TextColor else Muted, fontSize = 12.5.sp, fontWeight = if (now) FontWeight.Bold else FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        // A portal's counts grow as it's used: they show on the provider page, not here.
                        if (now) Text(if (p.count > 0 && !vm.loadingPortal) NumberFormat.getIntegerInstance().format(p.count) else "…", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (vm.loadingPortal) Text(tr("Films and series load as you open them, so this is quick. What each section holds shows in Settings, under your provider."), color = Muted, fontSize = 11.sp)
            PillButton(tr("Cancel"), vm::cancelLoading, Modifier.focusRequester(focus))
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/** What's loaded from the provider, with Reload and Change provider. Shown in Settings. */
@Composable
fun ProviderPanel(
    s: SavedSummary,
    error: ProviderError?,
    pkg: PackageServers?,
    onReload: () -> Unit,
    onEdit: () -> Unit,
    onChange: () -> Unit,
    title: String? = null,
    /** A portal's sections and counts (instead of Live, Movies and Series). */
    portal: dev.hew7.tv.data.PortalCounts? = null,
) {
    var confirmForget by remember { mutableStateOf(false) }
    val nf = NumberFormat.getIntegerInstance()
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text("CONNECTED", color = Muted, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
        Text(title ?: s.source.ifEmpty { tr("Your TV service") }, color = TextColor, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        val details = buildList {
            add(tr("Updated ") + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.loadedAt)))
            s.expiresAt?.let { add(tr("Account active until ") + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it * 1000))) }
        }
        Text(details.joinToString(" · "), color = Muted, fontSize = 11.sp)
        // What kind of provider this is, and a portal's sections the app doesn't open yet.
        Sections.providerType?.let { type ->
            val extras = Sections.notYetShown
            Text(
                type + if (extras.isEmpty()) "" else tr(" · also has {}, which Hew7 TV doesn't open yet", extras.joinToString { tr(it) }),
                color = Muted, fontSize = 11.sp,
            )
        }
        if (Sections.stillLoading) {
            Text(tr("Still loading the rest of {} and {} in the background…", Sections.label(Tab.MOVIES), Sections.label(Tab.SERIES)), color = Muted, fontSize = 11.sp)
        }
        if (pkg != null) {
            Text(
                if (pkg.active == 0) (if (pkg.servers.size == 1) tr("Package with 1 server.") else tr("Package with {} servers: using the main one.", pkg.servers.size))
                else tr("Using backup server {} of {}; the main one is checked every few minutes.", pkg.active, pkg.servers.size - 1),
                color = if (pkg.active == 0) Muted else Warn, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        if (s.insecure) Text(tr("Not encrypted: your provider only works over plain http."), color = Warn, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        if (portal != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            // Each section the portal has; "+" where more arrives as its categories are opened.
            Stat(Sections.label(Tab.LIVE), nf.format(portal.tv), Modifier.weight(1f))
            Stat(Sections.label(Tab.MOVIES), nf.format(portal.videoClub) + if (portal.videoClubMore) "+" else "", Modifier.weight(1f))
            if (portal.series > 0) Stat(tr("Series"), nf.format(portal.series) + if (portal.seriesMore) "+" else "", Modifier.weight(1f))
            if (portal.radio > 0) Stat(tr("Radio"), nf.format(portal.radio), Modifier.weight(1f))
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            Stat(Sections.label(Tab.LIVE), nf.format(s.live), Modifier.weight(1f))
            Stat(Sections.label(Tab.MOVIES), nf.format(s.movies), Modifier.weight(1f))
            Stat(tr("Series"), nf.format(s.series), Modifier.weight(1f))
        }
        if (s.skipped > 0) Text(tr("{} entries were left out because they were broken or used an unsupported address.", nf.format(s.skipped)), color = Muted, fontSize = 10.5.sp)
        if (error != null) Text(tr("Reload failed: ") + message(error) + tr(" Your previous list is still here."), color = Warn, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        GuideLine(s.guide, nf)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            PillButton(tr("Reload"), onReload, icon = Icons.reload)
            PillButton(tr("Edit"), onEdit)
            // One button whose label changes, so the remote focus stays on it for the confirming press.
            PillButton(if (confirmForget) tr("Yes, remove and log out") else tr("Remove and Log Out"), {
                if (confirmForget) onChange() else confirmForget = true
            })
        }
    }
}

/** A failed reload, in words, for the home screen. */
fun reloadFailure(error: ProviderError): String = tr("Reload failed: ") + message(error) + tr(" Your previous list is still here.")

@Composable
private fun GuideLine(g: GuideStatus?, nf: NumberFormat) {
    val error = g?.lastError
    val text = when {
        g?.loadedAt != null && error == null ->
            tr("TV guide: {} programmes for {} channels.", nf.format(g.programmes), nf.format(g.matchedChannels))
        error == "NO_GUIDE" -> tr("Your provider doesn't offer a TV guide.")
        error != null -> tr("The TV guide couldn't be loaded: ") +
            (runCatching { message(ProviderError.valueOf(error)) }.getOrNull() ?: tr("unknown problem.")) +
            if (g.loadedAt != null) tr(" The previous guide is still used.") else ""
        else -> return
    }
    Text(text, color = if (error != null && error != "NO_GUIDE") Warn else Muted, fontSize = 10.5.sp)
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(Surface2, RoundedCornerShape(13.dp)).padding(11.dp)) {
        Text(value, color = TextColor, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    type: KeyboardType,
    secret: Boolean = false,
    hiddenAtFirst: Boolean = true,
) {
    // A secret field has an eye button beside it (▶ to reach it) to show or hide what's typed.
    var hidden by remember { mutableStateOf(secret && hiddenAtFirst) }
    // Moving onto a field only highlights it; OK opens the keyboard (see TvTextField).
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TvTextField(value, onChange, hint, type, maxLength = Limits.MAX_URL_LENGTH, modifier = Modifier.weight(1f), secret = hidden)
            if (secret) RoundIconButton(if (hidden) Icons.show else Icons.hide, { hidden = !hidden })
        }
    }
}

private fun message(e: ProviderError): String = when (e) {
    ProviderError.INVALID_ADDRESS -> tr("That address doesn't look right. Check it and try again.")
    ProviderError.NOT_ENCRYPTED -> tr("The provider tried to switch to an unencrypted connection, so Hew7 TV stopped.")
    ProviderError.REDIRECT_BLOCKED -> tr("The provider tried to send the {} to an address on your home network, so Hew7 TV stopped.", Device.noun)
    ProviderError.CANNOT_CONNECT -> tr("Couldn't reach the provider. Check the address and your internet connection.")
    ProviderError.TIMEOUT -> tr("The provider took too long to answer. Try again in a moment.")
    ProviderError.WRONG_LOGIN -> tr("The username or password isn't right.")
    ProviderError.ACCOUNT_NOT_ACTIVE -> tr("Your provider says this account isn't active.")
    ProviderError.ACCOUNT_EXPIRED -> tr("Your provider says this account has expired.")
    ProviderError.NOT_A_PLAYLIST -> tr("That link didn't return a playlist. Check the link from your provider.")
    ProviderError.BAD_RESPONSE -> tr("The provider sent something Hew7 TV couldn't read.")
    ProviderError.TOO_LARGE -> tr("The provider sent far more data than any TV list needs, so Hew7 TV stopped.")
    ProviderError.TOO_MANY_ITEMS -> tr("The list has more entries than Hew7 TV allows, so it stopped.")
    ProviderError.SERVER_ERROR -> tr("The provider's server had a problem. Try again later.")
    ProviderError.TURNED_AWAY -> tr("The provider's server (Cloudflare) turned Hew7 TV away before the provider saw it. Some providers only let their own apps in.")
    ProviderError.NOT_A_PORTAL -> tr("No portal answered at this address. Ask your provider for the full portal address, often ending in /c/.")
}
