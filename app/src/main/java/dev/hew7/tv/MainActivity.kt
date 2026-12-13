package dev.hew7.tv

import okio.source
import dev.hew7.tv.ui.Device
import android.view.WindowManager
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.viewmodel.initializer
import coil3.ImageLoader
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.data.Hew7Link
import dev.hew7.tv.data.ImageLoading
import dev.hew7.tv.data.LiveChannel
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.live.LiveViewModel
import dev.hew7.tv.platform.androidFont
import dev.hew7.tv.platform.get
import dev.hew7.tv.player.PlayItem
import dev.hew7.tv.player.Pip
import dev.hew7.tv.player.PlayerScreen
import dev.hew7.tv.player.VodPlayerScreen
import dev.hew7.tv.setup.SetupViewModel
import dev.hew7.tv.ui.Appearance
import dev.hew7.tv.ui.BackPresses
import dev.hew7.tv.ui.ClockFormat
import dev.hew7.tv.ui.Motion
import dev.hew7.tv.ui.Tokens
import dev.hew7.tv.vod.VodViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toOkioPath

/** Hew7 TV on Android: the shared app (App.kt) in an activity, with the Media3 players and Hew7's link. */
class MainActivity : ComponentActivity() {
    private val setup: SetupViewModel by viewModels { factory { SetupViewModel(it) } }
    private val live: LiveViewModel by viewModels { factory { LiveViewModel(it) } }
    private val vod: VodViewModel by viewModels { factory { VodViewModel(it) } }

    /** Builds a view model with the app's repository (view models no longer know about Android). */
    // Reified, so each builder is registered for its own view model class (not the general ViewModel).
    private inline fun <reified V : androidx.lifecycle.ViewModel> factory(crossinline make: (ProviderRepository) -> V) =
        androidx.lifecycle.viewmodel.viewModelFactory { initializer { make(ProviderRepository.get(application)) } }

    private val signals = AppSignals()

    private val host = object : AppHost {
        override fun images(repo: ProviderRepository): ImageLoader = ImageLoading.create(this@MainActivity, cacheDir.toOkioPath(), repo)

        @Composable
        override fun LivePlayer(repo: ProviderRepository, channels: List<LiveChannel>, start: Int, images: ImageLoader, onGuide: (Int) -> Unit, onExit: (Int) -> Unit) =
            PlayerScreen(repo, channels, start, images, onGuide, onExit)

        @Composable
        override fun VodPlayer(repo: ProviderRepository, items: List<PlayItem>, start: Int, startPositionMs: Long, images: ImageLoader, onExit: () -> Unit) =
            VodPlayerScreen(repo, items, start, startPositionMs, images, onExit)

        override fun exit() = finish()
    }

    override fun onStop() {
        super.onStop()
        appearanceJob?.cancel()
        signals.leftScreen(ProviderRepository.get(this), live, vod)
        // What's being watched, on Android TV's Play Next row.
        val repo = ProviderRepository.get(this)
        val app = applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { runCatching { dev.hew7.tv.home.WatchNext.publish(app, repo) } }
    }

    // Settings › Exit: closes the app and takes it off the recent apps (recordings carry on in their service).
    private val exitApp: () -> Unit = { finishAndRemoveTask() }

    /** Keeps the screen on (no screensaver, no sleep) while asked, e.g. while a phone fills in setup. */
    private val stayAwake: (Boolean) -> Unit = { on ->
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // Android's file picker, for a playlist file. Only the one file picked is readable to the app, and
    // only for the moment it's copied into the app's own storage.
    private var picked: kotlinx.coroutines.CompletableDeferred<android.net.Uri?>? = null
    private val openDocument = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        picked?.complete(uri)
        picked = null
    }

    private val pickPlaylist: suspend () -> dev.hew7.tv.ui.PickedFile? = pick@{
        val wait = kotlinx.coroutines.CompletableDeferred<android.net.Uri?>()
        picked?.complete(null)
        picked = wait
        // Any type: file managers often don't label .m3u files; the content is checked when it's copied.
        runCatching { openDocument.launch(arrayOf("*/*")) }.onFailure { wait.complete(null) }
        val uri = wait.await() ?: return@pick null
        val name = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: "Playlist file"
        dev.hew7.tv.ui.PickedFile(name) {
            (contentResolver.openInputStream(uri) ?: throw java.io.IOException("can't open the file")).source()
        }
    }

    // Android's own voice input, for search: it listens and gives back the words; the app hears nothing itself.
    private var heard: kotlinx.coroutines.CompletableDeferred<String?>? = null
    private val recognise = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        heard?.complete(result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull())
        heard = null
    }
    private fun speechIntent() = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    private val listen: suspend () -> String? = {
        val wait = kotlinx.coroutines.CompletableDeferred<String?>()
        heard?.complete(null)
        heard = wait
        runCatching { recognise.launch(speechIntent()) }.onFailure { wait.complete(null) }
        wait.await()
    }

    // Android's Save window, for a backup: the file goes where the viewer chooses.
    private var created: kotlinx.coroutines.CompletableDeferred<android.net.Uri?>? = null
    private val createDocument = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        created?.complete(uri)
        created = null
    }

    private val saveBackup: suspend (String, ByteArray) -> Boolean = save@{ name, data ->
        val wait = kotlinx.coroutines.CompletableDeferred<android.net.Uri?>()
        created?.complete(null)
        created = wait
        runCatching { createDocument.launch(name) }.onFailure { wait.complete(null) }
        val uri = wait.await() ?: return@save false
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { contentResolver.openOutputStream(uri, "wt")?.use { it.write(data) } != null }.getOrDefault(false)
        }
    }

    // Picture-in-picture, on a phone only (a TV has the screen to itself): a playing video shrinks into a
    // small floating window when the viewer leaves the app, with play/pause on it.
    private val pipAllowed by lazy {
        !packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    // The floating window's play/pause: a broadcast only this app can send (set to this package,
    // immutable) and only this app receives (not exported).
    private val pipReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            if (intent.action != ACTION_PIP_PLAY) return
            Pip.togglePlay()
        }
    }

    private fun pipParams(): android.app.PictureInPictureParams {
        val video = Pip.player?.videoSize
        // Android refuses shapes beyond 2.39:1 either way (kept a little inside, so rounding can't cross it).
        val shape = if (video == null || video.width <= 0 || video.height <= 0) 16 / 9f
        else (video.width * video.pixelWidthHeightRatio / video.height).coerceIn(1 / 2.38f, 2.38f)
        val ratio = android.util.Rational((shape * 1000).toInt(), 1000)
        val playing = Pip.player?.playWhenReady == true
        val label = dev.hew7.tv.i18n.tr(if (playing) "Pause" else "Play")
        val action = android.app.RemoteAction(
            android.graphics.drawable.Icon.createWithResource(this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
            label, label,
            android.app.PendingIntent.getBroadcast(this, 0, Intent(ACTION_PIP_PLAY).setPackage(packageName),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT),
        )
        return android.app.PictureInPictureParams.Builder().setAspectRatio(ratio).setActions(listOf(action)).apply {
            // Android 12+: the swipe up itself shrinks the video into the window, in one smooth movement.
            if (android.os.Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(Pip.ready)
        }.build()
    }

    private val pipChanged: () -> Unit = { runCatching { setPictureInPictureParams(pipParams()) } }

    // Home or the swipe up before Android 12: a video that's playing goes into the floating window instead of pausing.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pipAllowed && android.os.Build.VERSION.SDK_INT < 31 && Pip.ready) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        Pip.active = isInPictureInPictureMode
    }

    override fun onDestroy() {
        if (pipAllowed) runCatching { unregisterReceiver(pipReceiver) }
        // Only this window's own: a newer one may already have set its own.
        if (Pip.changed === pipChanged) Pip.changed = {}
        if (Device.exitApp === exitApp) Device.exitApp = null
        // Device outlives this activity; it mustn't keep a closed window.
        if (Device.saveBackupFile === saveBackup) Device.saveBackupFile = null
        if (Device.pickBackupFile === pickPlaylist) Device.pickBackupFile = null
        if (Device.stayAwake === stayAwake) Device.stayAwake = {}
        if (Device.pickPlaylistFile === pickPlaylist) Device.pickPlaylistFile = null
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Device.stayAwake = stayAwake
        Device.exitApp = exitApp
        // A window closed while floating may never have said so; a new one starts full screen.
        Pip.active = false
        // The recent-apps list shows a blank card, not the screen (which may be the setup form or a locked group).
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        if (pipAllowed) androidx.core.content.ContextCompat.registerReceiver(this, pipReceiver,
            android.content.IntentFilter(ACTION_PIP_PLAY), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        if (pipAllowed) Pip.changed = pipChanged
        // Only offered where Android has a file picker (many TVs don't).
        val hasPicker = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("*/*")
            .resolveActivity(packageManager) != null
        Device.pickPlaylistFile = pickPlaylist.takeIf { hasPicker }
        // Backups use the same picker to open, and Android's Save window to save.
        Device.pickBackupFile = pickPlaylist.takeIf { hasPicker }
        Device.saveBackupFile = saveBackup.takeIf { hasPicker }
        // Voice search only where Android has voice input.
        Device.listen = listen.takeIf { speechIntent().resolveActivity(packageManager) != null }
        // A phone (no TV interface) calls itself one in messages: "This phone can't play...".
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) Device.noun = "phone"
        val repo = ProviderRepository.get(this)
        // Recording and downloads, into the app's own Movies folder.
        dev.hew7.tv.record.RecordingService.setUp(this)
        // Opened from a Play Next card on the TV's home screen.
        dev.hew7.tv.home.WatchNext.opened(intent)?.let { signals.openItem = it }
        // Test shortcuts for development on a TV: `adb shell am start -n dev.hew7.tv/.MainActivity
        // --es dev.hew7.tv.TEST_PLAYLIST <link> [--es dev.hew7.tv.TEST_GUIDE <link>]`.
        // Debug builds only; release builds never read them.
        if (BuildConfig.DEBUG) {
            intent?.getStringExtra("dev.hew7.tv.TEST_GUIDE")?.let { link ->
                repo.debugGuide = (ProviderUrl.parse(link) as? UrlCheck.Valid)?.url
            }
            // "<server> <username> <password>" of a local test server, never a real login.
            intent?.getStringExtra("dev.hew7.tv.TEST_XTREAM")?.split(' ')?.takeIf { it.size == 3 }?.let { (server, user, pass) ->
                setup.mode = SetupViewModel.Mode.LOGIN
                setup.server = server
                setup.username = user
                setup.password = pass
                setup.connect()
            }
            // "<name>|<server>,<server>…|<username>|<password>" of local test servers, never a real login.
            intent?.getStringExtra("dev.hew7.tv.TEST_PACKAGE")?.split('|')?.takeIf { it.size == 4 }?.let { (name, servers, user, pass) ->
                setup.debugAddPackage(name, servers.split(','), user, pass)
            }
            intent?.getStringExtra("dev.hew7.tv.TEST_PLAYLIST")?.let { link ->
                setup.mode = SetupViewModel.Mode.PLAYLIST
                setup.playlist = link
                setup.connect()
            }
        }
        // The bundled fonts, before anything is drawn.
        Appearance.fonts = ::androidFont
        Appearance.chosenFont = repo.settings.fontChoice
        dev.hew7.tv.i18n.I18n.use(repo.settings.language)
        // Where the TV is (from its time zone), for the Automatic theme.
        Appearance.locate(
            assets.open("timezones.tsv").bufferedReader().use { it.readText() },
            runCatching { android.icu.util.TimeZone.getRegion(java.util.TimeZone.getDefault().id) }.getOrNull()?.takeIf { it.length == 2 },
        )
        // Hew7's look, read once now so the first frame already matches (a quick local query).
        Appearance.apply(repo.settings.themeChoice, Hew7Link.read(this))
        // Hew7 TV's animations, unless turned off here or in Android's accessibility settings.
        Motion.systemAllows = {
            android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }
        Motion.update(repo.settings.animations)
        ClockFormat.is24Hour = { android.text.format.DateFormat.is24HourFormat(this) }
        // The window behind the app matches the theme, so nothing flashes a different colour at start.
        window.setBackgroundDrawable(Tokens.Bg.toArgb().toDrawable())
        if (intent?.action == ACTION_GUIDE) signals.guideRequests++
        // On a phone, the whole screen: the status and navigation bars hide (a swipe brings them back).
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        // The remote's Back goes to Hew7 TV's own Back handling (ui/Back.kt) whenever a screen wants it.
        val back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { BackPresses.press() }
        }
        onBackPressedDispatcher.addCallback(this, back)
        setContent {
            // Read while drawing (not only in the effect), so this runs again whenever a screen's wish for Back changes.
            val backVersion = BackPresses.version
            SideEffect { if (backVersion >= 0) back.isEnabled = BackPresses.wanted }
            FitTvLayout { Hew7App(repo, setup, live, vod, host, signals) }
        }
    }

    /**
     * The screens are laid out for a TV (960 × 540). A TV is exactly that, so nothing changes there; a
     * phone held sideways is shorter, so the whole layout is scaled down to fit, as on a PC. The text
     * scales with it (a phone's own text size would otherwise outgrow the TV layout).
     */
    @Composable
    private fun FitTvLayout(content: @Composable () -> Unit) {
        val screen = LocalConfiguration.current
        val scale = minOf(screen.screenWidthDp / 960f, screen.screenHeightDp / 540f)
        if (scale >= 0.98f) return content()
        val density = LocalDensity.current.density
        CompositionLocalProvider(LocalDensity provides Density(density * scale, fontScale = 1f)) { content() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_GUIDE) signals.guideRequests++
        dev.hew7.tv.home.WatchNext.opened(intent)?.let { signals.openItem = it }
    }

    private var appearanceJob: Job? = null

    override fun onStart() {
        super.onStart()
        // In case Android didn't say the floating window closed: back on screen, the player shows in full.
        Pip.active = isInPictureInPictureMode
        // Coming back to the front: lists due for their automatic refresh fetch quietly (no-op before setup is ready).
        setup.refreshIfDue(opening = true)
        // Picks up a change made in Hew7 (and Hew7's Auto theme turning at sunset) while visible.
        val settings = ProviderRepository.get(this).settings
        appearanceJob?.cancel()
        appearanceJob = MainScope().launch {
            while (true) {
                val link = withContext(Dispatchers.IO) { Hew7Link.read(this@MainActivity) }
                Appearance.apply(settings.themeChoice, link)
                delay(5 * 60_000L)
            }
        }
    }

    private companion object {
        const val ACTION_GUIDE = "dev.hew7.tv.action.GUIDE"
        const val ACTION_PIP_PLAY = "dev.hew7.tv.action.PIP_PLAY"
    }
}
