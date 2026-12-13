package dev.hew7.tv.desktop

import dev.hew7.tv.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.isCtrlPressed
import dev.hew7.tv.ui.WindowBar
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.runtime.LaunchedEffect
import java.awt.Dimension
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.application
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.WindowPosition
import coil3.ImageLoader
import coil3.PlatformContext
import dev.hew7.tv.AppHost
import dev.hew7.tv.AppSignals
import dev.hew7.tv.Hew7App
import dev.hew7.tv.data.Hew7Status
import dev.hew7.tv.data.ImageLoading
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.live.LiveViewModel
import dev.hew7.tv.platform.AppInfo
import dev.hew7.tv.platform.Platform
import dev.hew7.tv.platform.FolderFiles
import dev.hew7.tv.player.PlayItem
import dev.hew7.tv.setup.SetupViewModel
import dev.hew7.tv.ui.Appearance
import dev.hew7.tv.ui.Device
import dev.hew7.tv.ui.BackPresses
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.vod.VodViewModel
import okio.Path.Companion.toOkioPath
import java.nio.file.Path
import java.nio.file.Paths

fun main() {
    AppInfo.versionName = BuildInfo.VERSION
    // Release builds never log; development builds write to the console.
    AppInfo.debug = BuildInfo.DEBUG
    if (BuildInfo.DEBUG) AppInfo.logger = { tag, message -> System.err.println("${tag}: ${message}") }
    val home = appFolder()
    // Already open: that window comes to the front instead of a second copy starting.
    if (!SingleInstance.claim(home)) {
        SingleInstance.showOther()
        return
    }
    val repo = ProviderRepository.start(
        Platform(DesktopSqlFiles(home.resolve("databases")), DesktopPrefsFiles(home.resolve("settings")), DpapiSealer(), FolderFiles(home.resolve("files"))),
    )
    // What the screens say about this device: a PC, its keyboard, and how it keeps logins safe.
    Device.noun = "PC"
    Device.pickPlaylistFile = ::pickPlaylistFile
    // Recording: into Videos\Hew7 TV, while the app is open.
    dev.hew7.tv.record.FileRecorder.start(repo, home.toFile(), java.io.File(java.io.File(System.getProperty("user.home"), "Videos"), "Hew7 TV")) {
        java.awt.Desktop.getDesktop().open(it)
    }
    dev.hew7.tv.record.Recordings.recorder = dev.hew7.tv.record.FileRecorder
    Device.saveBackupFile = ::saveBackupFile
    Device.pickBackupFile = ::pickBackupFile
    Device.system = "Windows"
    Device.isTv = false
    Device.hasSystemBack = false
    Device.keyNames = mapOf("Back" to "Esc", "OK" to "Enter")
    Device.stayAwake = ::stayAwake
    Device.loginProtection = "Your login is encrypted with Windows' own protection for your user account (DPAPI), so only you, signed in to this PC, can read it, and it never leaves this PC."
    Device.decoderNotice = "Video and sound are decoded with FFmpeg (ffmpeg.org), licensed under the LGPL 3; its licence and where to get its source are in the licences folder installed with Hew7 TV."
    Appearance.fonts = ::desktopFont
    Appearance.chosenFont = repo.settings.fontChoice
    dev.hew7.tv.i18n.I18n.use(repo.settings.language)
    // Where the PC is (from its time zone), for the Automatic theme.
    Appearance.locate(
        checkNotNull(object {}.javaClass.getResourceAsStream("/timezones.tsv")).bufferedReader().use { it.readText() },
        null,
    )
    // Hew7 (the launcher) is an Android app, so on a PC there's nothing to match.
    Appearance.apply(repo.settings.themeChoice, Hew7Status.Unavailable)

    val setup = SetupViewModel(repo)
    // Development builds only: start with a test playlist or a local test server (never a real login).
    if (BuildInfo.DEBUG) {
        System.getProperty("hew7tv.testPlaylist")?.let { link ->
            setup.mode = SetupViewModel.Mode.PLAYLIST
            setup.playlist = link
            setup.connect()
        }
        // "<server> <username> <password>"
        System.getProperty("hew7tv.testXtream")?.split(' ')?.takeIf { it.size == 3 }?.let { (server, user, pass) ->
            setup.mode = SetupViewModel.Mode.LOGIN
            setup.server = server
            setup.username = user
            setup.password = pass
            setup.connect()
        }
    }
    val live = LiveViewModel(repo)
    val vod = VodViewModel(repo)
    val signals = AppSignals()

    application {
        val host = remember {
            object : AppHost {
                override fun images(repo: ProviderRepository): ImageLoader =
                    ImageLoading.create(PlatformContext.INSTANCE, home.resolve("images").toOkioPath(), repo)

                @Composable
                override fun LivePlayer(repo: ProviderRepository, channels: List<LiveChannel>, start: Int, images: ImageLoader, onGuide: (Int) -> Unit, onExit: (Int) -> Unit) =
                    DesktopLivePlayer(repo, channels, start, images, onGuide, onExit)

                @Composable
                override fun VodPlayer(repo: ProviderRepository, items: List<PlayItem>, start: Int, startPositionMs: Long, images: ImageLoader, onExit: () -> Unit) =
                    DesktopVodPlayer(repo, items, start, startPositionMs, images, onExit)

                override fun exit() = exitApplication()
            }
        }
        val keys = remember { KeyFocus() }
        // Search lives in the window's own bar here.
        WindowBar.hasSearch = true
        // Opens maximised (the screen above the taskbar), as a TV app fills the screen.
        val windowState = remember { workArea().let { r -> WindowState(position = WindowPosition(r.x.dp, r.y.dp), size = DpSize(r.width.dp, r.height.dp)) } }
        Window(
            onCloseRequest = ::exitApplication,
            title = "Hew7 TV",
            icon = painterResource("icon.png"),
            state = windowState,
            // Hew7 TV draws its own window controls (WindowChrome), like a TV app with no title bar.
            undecorated = true,
            // See-through only where nothing is drawn: while libmpv plays, its picture shows from behind.
            transparent = true,
            // Esc is the remote's Back. Only when a screen wants Back, so Esc still closes menus otherwise.
            onPreviewKeyEvent = { e ->
                when {
                    // Ctrl+F: the search box in the window's bar.
                    e.type == KeyEventType.KeyDown && e.isCtrlPressed && e.key == Key.F -> runCatching { SearchBoxFocus.requester.requestFocus() }.isSuccess
                    // While the search box has the keyboard, its keys (Esc, arrows, Enter) are its own.
                    SearchBoxFocus.active -> false
                    else -> (e.key == Key.Escape && e.type == KeyEventType.KeyDown && BackPresses.press()) || keys.findFocus(e)
                }
            },
        ) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(800, 450) }
            // Minimising the window counts as leaving the screen: locks lock again and a private space closes.
            LaunchedEffect(windowState.isMinimized) { if (windowState.isMinimized) signals.leftScreen(repo, live, vod) }
            WindowChrome(windowState, repo, onClose = ::exitApplication) {
                TvScale(keys) { Hew7App(repo, setup, live, vod, host, signals) }
            }
        }
    }
}

/**
 * The screens are laid out for a TV (960 × 540 at its scale). Here they're scaled to fill the window,
 * so the app looks the same at any window size or display scaling.
 */
@Composable
private fun TvScale(keys: KeyFocus, content: @Composable () -> Unit) {
    val focus = LocalFocusManager.current
    keys.manager = focus
    // Arrow keys move focus as a TV remote does (on a PC only Tab does that by default). This runs
    // only for presses no screen used itself, as on the TV.
    val arrows = Modifier.onKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
        val direction = when (e.key) {
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionLeft -> FocusDirection.Left
            Key.DirectionRight -> FocusDirection.Right
            else -> return@onKeyEvent false
        }
        focus.moveFocus(direction)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(if (PlayerWindow.videoBehind) VideoHole else Tokens.Bg).onFocusChanged { keys.anything = it.hasFocus }.then(arrows)) {
        val scale = minOf(constraints.maxWidth / 960f, constraints.maxHeight / 540f)
        CompositionLocalProvider(LocalDensity provides Density(scale, fontScale = 1f)) { content() }
    }
}

/**
 * On a TV, the first remote press after the focused button disappears (a closed player, say) finds a
 * new one. On a PC key presses only reach a focused element, so with nothing focused this does it:
 * an arrow or Enter then puts focus on the first button, as the TV would.
 */
private class KeyFocus {
    var manager: FocusManager? = null
    var anything = false

    fun findFocus(e: KeyEvent): Boolean {
        if (anything || SearchBoxFocus.active || e.type != KeyEventType.KeyDown) return false
        if (e.key !in listOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.Enter)) return false
        return manager?.moveFocus(FocusDirection.Next) == true
    }
}

/** The user's own data folder (%LOCALAPPDATA%\Hew7 Studio\Hew7 TV), which other users on the PC can't read. */
private fun appFolder(): Path {
    val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: Paths.get(System.getProperty("user.home"), "AppData", "Local").toString()
    // Not "%LOCALAPPDATA%\Hew7 TV": that's where the installer puts the app itself, and settings must
    // never sit among files an update or uninstall replaces.
    return Paths.get(base, "Hew7 Studio", if (BuildInfo.DEBUG) "Hew7 TV (dev)" else "Hew7 TV")
}

/**
 * Windows' own Open dialog, for a playlist file (.m3u, .m3u8). Only the file picked is read, once,
 * to copy it into Hew7 TV's own folder; null when nothing was picked.
 */
private suspend fun pickPlaylistFile(): dev.hew7.tv.ui.PickedFile? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
    val owner = PlayerWindow.window as? java.awt.Frame
    val dialog = java.awt.FileDialog(owner, tr("Choose a Playlist File"), java.awt.FileDialog.LOAD).apply {
        // Windows' dialog uses this pattern; the filter below is for the others.
        file = "*.m3u;*.m3u8"
        setFilenameFilter { _, name -> name.endsWith(".m3u", ignoreCase = true) || name.endsWith(".m3u8", ignoreCase = true) }
        isVisible = true
    }
    val dir = dialog.directory ?: return@withContext null
    val name = dialog.file ?: return@withContext null
    val path = java.nio.file.Paths.get(dir, name)
    if (!java.nio.file.Files.isRegularFile(path)) return@withContext null
    dev.hew7.tv.ui.PickedFile(name) { okio.FileSystem.SYSTEM.source(okio.Path.Companion.run { path.toOkioPath() }) }
}

/** Windows' Save window, for a backup (written beside, then moved into place). */
private suspend fun saveBackupFile(name: String, data: ByteArray): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
    val dialog = java.awt.FileDialog(PlayerWindow.window as? java.awt.Frame, tr("Save a Hew7 TV Backup"), java.awt.FileDialog.SAVE).apply {
        file = name
        isVisible = true
    }
    val dir = dialog.directory ?: return@withContext false
    var chosen = dialog.file ?: return@withContext false
    if (!chosen.endsWith(".hew7backup", ignoreCase = true)) chosen += ".hew7backup"
    val target = java.nio.file.Paths.get(dir, chosen)
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val part = target.resolveSibling(target.fileName.toString() + ".part")
            java.nio.file.Files.write(part, data)
            java.nio.file.Files.move(part, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }.isSuccess
    }
}

/** Windows' Open window, for a backup to restore. */
private suspend fun pickBackupFile(): dev.hew7.tv.ui.PickedFile? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
    val dialog = java.awt.FileDialog(PlayerWindow.window as? java.awt.Frame, tr("Choose a Hew7 TV Backup"), java.awt.FileDialog.LOAD).apply {
        file = "*.hew7backup"
        setFilenameFilter { _, n -> n.endsWith(".hew7backup", ignoreCase = true) }
        isVisible = true
    }
    val dir = dialog.directory ?: return@withContext null
    val name = dialog.file ?: return@withContext null
    val path = java.nio.file.Paths.get(dir, name)
    if (!java.nio.file.Files.isRegularFile(path)) return@withContext null
    dev.hew7.tv.ui.PickedFile(name) { okio.FileSystem.SYSTEM.source(okio.Path.Companion.run { path.toOkioPath() }) }
}
