package dev.hew7.tv.setup

import dev.hew7.tv.i18n.tr
import dev.hew7.tv.core.provider.m3u.PlaylistCsv
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import dev.hew7.tv.data.PackageServers
import dev.hew7.tv.data.Profiles
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.LoadProgress
import dev.hew7.tv.core.provider.LoadStep
import dev.hew7.tv.core.provider.ProviderConfig
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import dev.hew7.tv.core.provider.stalker.StalkerMac
import dev.hew7.tv.core.security.Secret
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.data.SavedSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import dev.hew7.tv.ui.Sections

// Given the repository rather than an Android Application, so it runs on every system.
class SetupViewModel(val repo: ProviderRepository) : ViewModel() {

    sealed interface Screen {
        data object Starting : Screen
        data class Setup(val error: ProviderError? = null, val consent: InsecureConsent? = null) : Screen
        data object Loading : Screen
        data class Ready(val summary: SavedSummary, val error: ProviderError? = null) : Screen
    }

    /** Waiting for the viewer to agree to use [config] (and a package's [pkg] servers) without encryption. */
    class InsecureConsent(val config: ProviderConfig, val afterHttpsFailed: Boolean, val pkg: PackageServers? = null)

    enum class Mode { LOGIN, PLAYLIST, PACKAGE, PORTAL }

    private var job: Job? = null

    var screen by mutableStateOf<Screen>(Screen.Starting)
        private set

    private val _progress = MutableStateFlow(LoadProgress(LoadStep.CHECKING_ACCOUNT, 0))
    val progress: StateFlow<LoadProgress> = _progress

    // What the viewer is typing. Kept only in memory, never in saved instance state.
    var mode by mutableStateOf(Mode.LOGIN)
    var server by mutableStateOf("")
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    var playlist by mutableStateOf("")

    /** What a list import added (shown on Home until the next change); null otherwise. */
    var notice by mutableStateOf<String?>(null)
        private set
    var portal by mutableStateOf("")
    /** A Stalker portal's MAC address; it works like a password. */
    var mac by mutableStateOf("")
    /** A portal's device identity, when the provider registered specific values (empty: made from the MAC). */
    var serial by mutableStateOf("")
    var deviceId by mutableStateOf("")
    var deviceId2 by mutableStateOf("")
    var signature by mutableStateOf("")
    var packageName by mutableStateOf("")
    /** A package's server addresses as typed, main first (at most [PackageServers.MAX]). */
    val servers = mutableStateListOf("")

    /** Set when Connect was pressed on a package without a name. */
    var nameMissing by mutableStateOf(false)

    /** The provider to go back to while adding another one, or null when not adding. */
    private var addingFrom: String? = null
    private var editing = false

    /** True when setup was opened from Settings (adding or editing), so Back can leave it. */
    var canCancel by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            val saved = repo.savedSummary()
            // Only if nothing else (e.g. a connect) has moved the screen on meanwhile.
            if (screen == Screen.Starting) {
                screen = if (saved != null && repo.savedConfig() != null) Screen.Ready(saved) else Screen.Setup()
            }
        }
    }

    /** Shows what the provider now in use has (after switching to another saved one). */
    /**
     * Shows the saved lists of the provider in use. After switching to another provider ([fetchIfDue]),
     * its lists are also fetched quietly when they are due (Settings → Automatic refresh).
     */
    fun refresh(fetchIfDue: Boolean = false) {
        job?.cancel()
        if (fetchIfDue) quietJob?.cancel()
        viewModelScope.launch {
            val saved = repo.savedSummary()
            val config = repo.savedConfig()
            // A provider saved from a list but never opened yet loads now, rather than showing a blank form.
            if (saved == null && config != null) return@launch start(config, offerHttpFallback = false)
            screen = if (saved != null && config != null) Screen.Ready(saved) else Screen.Setup()
            if (fetchIfDue) refreshIfDue(opening = true)
        }
    }

    /** The address a phone opens to type the details in, while phone sign-in is on (see [PhoneSignIn]). */
    var phoneAddress by mutableStateOf<String?>(null)
        private set

    /** Set when details arrived from a phone, until they're changed or used. */
    var filledFromPhone by mutableStateOf(false)

    /** Set when phone sign-in couldn't start (the TV isn't on a home network). */
    var phoneUnavailable by mutableStateOf(false)

    private var phone: PhoneSignIn? = null

    /**
     * Offers sign-in from a phone for as long as the setup form is on screen: each address works once
     * and for five minutes, and a fresh one replaces it after it is used or runs out.
     */
    fun startPhoneSignIn() {
        stopPhoneSignIn()
        phoneWanted = true
        openPhoneSignIn()
    }

    private var phoneWanted = false

    private fun openPhoneSignIn() {
        phone?.stop()
        phoneUnavailable = false
        val signIn = PhoneSignIn { r ->
            // Arrives on the sign-in thread; the form is changed on the main thread.
            viewModelScope.launch {
                mode = r.mode
                when (r.mode) {
                    Mode.LOGIN -> { server = r.server; username = r.username; password = r.password }
                    Mode.PLAYLIST -> playlist = r.playlist
                    Mode.PORTAL -> { portal = r.portal; mac = r.mac; serial = r.serial; deviceId = r.deviceId; deviceId2 = r.deviceId2; signature = r.signature }
                    Mode.PACKAGE -> {
                        packageName = r.packageName
                        servers.clear()
                        servers.addAll(r.servers.take(PackageServers.MAX))
                        username = r.username
                        password = r.password
                        nameMissing = false
                    }
                }
                filledFromPhone = true
                phone = null
                if (phoneWanted) openPhoneSignIn() else phoneAddress = null
            }
        }
        phone = signIn
        viewModelScope.launch {
            val address = withContext(Dispatchers.IO) { runCatching { signIn.start() }.getOrNull() }
            if (phone !== signIn) { signIn.stop(); return@launch }
            if (address == null) { phoneUnavailable = true; phone = null } else phoneAddress = address
            // The page ends itself (its time ran out, or it was misused); a fresh address then takes
            // over, so the code on screen always works.
            while (phone === signIn && signIn.running) kotlinx.coroutines.delay(2_000)
            if (phone === signIn && phoneWanted) openPhoneSignIn()
        }
    }

    fun stopPhoneSignIn() {
        phoneWanted = false
        phone?.stop()
        phone = null
        phoneAddress = null
    }

    override fun onCleared() {
        stopPhoneSignIn()
        super.onCleared()
    }

    /** A new MAC in the MAG range, for the viewer to register with their provider. */
    fun makeMac() {
        mac = StalkerMac.generate(ByteArray(3).also { java.security.SecureRandom().nextBytes(it) })
    }

    fun addServer() {
        if (servers.size < PackageServers.MAX) servers += ""
    }

    /** Opens setup for another provider beside the saved ones. */
    fun startAdding() {
        notice = null
        job?.cancel()
        viewModelScope.launch {
            addingFrom = repo.beginNewProfile()
            editing = false
            canCancel = true
            clearAll()
            screen = Screen.Setup()
        }
    }

    /** Development only (the caller checks for a debug build): adds a package beside the saved providers. */
    fun debugAddPackage(name: String, addresses: List<String>, user: String, pass: String) {
        viewModelScope.launch {
            if (repo.savedConfig() != null) addingFrom = repo.beginNewProfile()
            canCancel = addingFrom != null
            clearAll()
            mode = Mode.PACKAGE
            packageName = name
            servers.clear()
            servers.addAll(addresses.take(PackageServers.MAX))
            username = user
            password = pass
            connect()
        }
    }

    /** Opens setup filled in with the provider in use, to change it. */
    fun startEditing() {
        notice = null
        val config = repo.savedForEditing() ?: return
        val pkg = repo.packageServers()
        val profile = repo.profiles.all().firstOrNull { it.id == repo.currentProfile() }
        clearAll()
        when (config) {
            is ProviderConfig.Xtream -> {
                mode = if (pkg != null) Mode.PACKAGE else Mode.LOGIN
                server = config.server.full()
                username = config.username.reveal()
                password = config.password.reveal()
                if (pkg != null) {
                    servers.clear()
                    servers.addAll(pkg.servers.map { it.full() })
                    packageName = profile?.name.orEmpty()
                }
            }
            is ProviderConfig.M3u -> {
                mode = Mode.PLAYLIST
                playlist = config.playlist.reveal()
            }
            // A picked file has nothing to edit: choosing another file replaces it.
            is ProviderConfig.LocalPlaylist -> mode = Mode.PLAYLIST
            is ProviderConfig.Stalker -> {
                mode = Mode.PORTAL
                portal = config.portal.full()
                mac = config.mac.reveal()
                serial = config.serial?.reveal().orEmpty()
                deviceId = config.deviceId?.reveal().orEmpty()
                deviceId2 = config.deviceId2?.reveal().orEmpty()
                signature = config.signature?.reveal().orEmpty()
            }
        }
        editing = true
        canCancel = true
        screen = Screen.Setup()
    }

    /** Leaves setup opened from Settings without changing anything. */
    fun cancelSetup() {
        stopPhoneSignIn()
        job?.cancel()
        val from = addingFrom
        addingFrom = null
        editing = false
        canCancel = false
        clearTyped()
        viewModelScope.launch {
            if (from != null) repo.discardNew(from)
            refresh()
        }
    }

    fun connect() {
        notice = null
        stopPhoneSignIn()
        filledFromPhone = false
        val config: ProviderConfig
        val typedScheme: Boolean
        if (mode == Mode.PACKAGE) {
            nameMissing = Profiles.cleanName(packageName).isEmpty()
            if (nameMissing) return
            if (username.isBlank() || password.isEmpty()) return fail(ProviderError.WRONG_LOGIN)
            val typed = servers.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(PackageServers.MAX)
            if (typed.isEmpty()) return fail(ProviderError.INVALID_ADDRESS)
            val urls = typed.map { parse(it) ?: return fail(ProviderError.INVALID_ADDRESS) }
            val pkg = PackageServers(urls, 0)
            val first = ProviderConfig.Xtream(urls[0], Secret(username.trim()), Secret(password), allowInsecure = false)
            if (urls.any { !it.isSecure }) {
                // One agreement covers the package: its servers are the same provider's.
                val insecure = ProviderConfig.Xtream(urls[0], first.username, first.password, allowInsecure = true)
                screen = Screen.Setup(consent = InsecureConsent(insecure, afterHttpsFailed = false, pkg = pkg))
                return
            }
            start(first, offerHttpFallback = false, pkg = pkg)
            return
        }
        if (mode == Mode.PORTAL) {
            val normalized = StalkerMac.normalize(mac) ?: return fail(ProviderError.WRONG_LOGIN)
            val url = parse(portal) ?: return fail(ProviderError.INVALID_ADDRESS)
            typedScheme = portal.contains("://")
            fun id(text: String) = dev.hew7.tv.core.provider.stalker.StalkerIdentity.clean(text)?.let(::Secret)
            config = ProviderConfig.Stalker(url, Secret(normalized), allowInsecure = false, id(serial), id(deviceId), id(deviceId2), id(signature))
        } else if (mode == Mode.LOGIN) {
            if (username.isBlank() || password.isEmpty()) return fail(ProviderError.WRONG_LOGIN)
            val url = parse(server) ?: return fail(ProviderError.INVALID_ADDRESS)
            typedScheme = server.contains("://")
            config = ProviderConfig.Xtream(url, Secret(username.trim()), Secret(password), allowInsecure = false)
        } else {
            val url = parse(playlist) ?: return fail(ProviderError.INVALID_ADDRESS)
            // A link to a .csv file is a list of playlists: each one becomes its own provider.
            if (url.path.endsWith(".csv", ignoreCase = true)) return importList(url)
            typedScheme = playlist.contains("://")
            config = ProviderConfig.M3u(Secret(url.full()), allowInsecure = false)
        }
        if (!isSecure(config)) {
            screen = Screen.Setup(consent = InsecureConsent(insecureCopy(config), afterHttpsFailed = false))
            return
        }
        start(config, offerHttpFallback = !typedScheme)
    }

    /**
     * Imports a list of playlists (CSV, https only): each https link in it is checked like a typed
     * one and saved as its own provider, up to the most Hew7 TV keeps; the first one then loads.
     * Unencrypted (http) links are left out rather than asked about one by one.
     */
    private fun importList(url: ProviderUrl) {
        if (!url.isSecure) return fail(ProviderError.NOT_ENCRYPTED)
        job?.cancel()
        loadingPlaylist = true
        loadingPortal = false
        _progress.value = LoadProgress(LoadStep.CHECKING_ACCOUNT, 0)
        screen = Screen.Loading
        job = viewModelScope.launch {
            try {
                // Editing a provider never replaces it with a list: the list is added beside it.
                if (editing) {
                    addingFrom = repo.beginNewProfile()
                    editing = false
                }
                val entries = PlaylistCsv.parse(repo.fetchPlaylistList(url))
                var unencrypted = 0
                val usable = entries.mapNotNull { e ->
                    val link = parse(e.link) ?: return@mapNotNull null
                    if (!link.isSecure) { unencrypted++; return@mapNotNull null }
                    Profiles.cleanName(e.name ?: link.host).ifEmpty { link.host } to ProviderConfig.M3u(Secret(link.full()), allowInsecure = false)
                }
                if (usable.isEmpty()) {
                    screen = backTo(addingFrom != null, ProviderError.NOT_A_PLAYLIST)
                    return@launch
                }
                val saved = repo.savePlaylists(usable.take(repo.freeProfileSlots() + 1))
                notice = buildString {
                    append((if (saved == 1) tr("Added 1 playlist") else tr("Added {} playlists", saved)) + tr(" from the list. Switch between them in Settings, Playlists & Account."))
                    if (usable.size > saved) append(tr(" {} more didn't fit: Hew7 TV keeps up to {} providers.", usable.size - saved, Profiles.MAX))
                    if (unencrypted > 0) append(tr(" {} left out: not encrypted (http).", unencrypted))
                }
                start(usable.first().second, offerHttpFallback = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProviderException) {
                screen = backTo(addingFrom != null, e.error)
            } catch (e: Exception) {
                screen = backTo(addingFrom != null, ProviderError.BAD_RESPONSE)
            }
        }
    }

    fun acceptInsecure() {
        val consent = (screen as? Screen.Setup)?.consent ?: return
        start(consent.config, offerHttpFallback = false, pkg = consent.pkg)
    }

    fun declineInsecure() {
        screen = Screen.Setup()
    }

    fun reload() {
        val config = repo.savedConfig() ?: run { screen = Screen.Setup(); return }
        // A package reloads from its main server first, like when it was added.
        val pkg = repo.packageServers()?.let { PackageServers(it.servers, 0) }
        start(config, offerHttpFallback = false, keepOnFailure = true, pkg = pkg)
    }

    private var quietJob: Job? = null

    /**
     * Automatic refresh: when the setting says the lists are due, fetches them again in the
     * background with no loading screen. The new lists replace the old only if everything loaded;
     * any failure keeps what's there and is tried again at the next check.
     */
    fun refreshIfDue(opening: Boolean) {
        val ready = screen as? Screen.Ready ?: return
        if (quietJob?.isActive == true || job?.isActive == true) return
        if (!repo.settings.autoRefresh.due(ready.summary.loadedAt, System.currentTimeMillis(), opening)) return
        val config = repo.savedConfig() ?: return
        val pkg = repo.packageServers()?.let { PackageServers(it.servers, 0) }
        quietJob = viewModelScope.launch {
            val ok = runCatching { repo.connect(config, progress = {}, pkg = pkg, onlyFor = repo.currentProfile()) }.isSuccess
            // Only if nothing else changed the screen meanwhile (a manual reload, another provider).
            if (ok && screen === ready) repo.savedSummary()?.let { screen = Screen.Ready(it) }
        }
    }

    /** Removes the provider in use; another saved one takes its place, or setup starts afresh. */
    fun changeProvider() {
        notice = null
        job?.cancel()
        viewModelScope.launch {
            val another = repo.forget()
            clearAll()
            if (another) refresh() else screen = Screen.Setup()
        }
    }

    fun cancelLoading() {
        job?.cancel()
    }

    /** True while a playlist (not a login) is loading, for the progress screen's list of steps. */
    var loadingPlaylist by mutableStateOf(false)
        private set

    /** True while a MAG portal is loading: it signs in as a box, and its films come later, as they're opened. */
    var loadingPortal by mutableStateOf(false)
        private set

    private fun start(config: ProviderConfig, offerHttpFallback: Boolean, keepOnFailure: Boolean = false, pkg: PackageServers? = null) {
        job?.cancel()
        // One load at a time: a background one (refresh, or the rest of a portal's lists) gives way.
        quietJob?.cancel()
        loadingPlaylist = config is ProviderConfig.M3u
        loadingPortal = config is ProviderConfig.Stalker
        _progress.value = LoadProgress(LoadStep.CHECKING_ACCOUNT, 0)
        screen = Screen.Loading
        val name = if (pkg != null && !keepOnFailure) packageName else null
        job = viewModelScope.launch {
            try {
                repo.connect(config, progress = { _progress.value = it }, pkg = pkg, name = name)
                addingFrom = null
                editing = false
                canCancel = false
                clearTyped()
                screen = repo.savedSummary()?.let { Screen.Ready(it) } ?: Screen.Setup()
            } catch (e: CancellationException) {
                screen = withContext(NonCancellable) { backTo(keepOnFailure, null) }
                throw e
            } catch (e: ProviderException) {
                screen = if (offerHttpFallback && e.error in FALLBACK_ERRORS) {
                    Screen.Setup(consent = InsecureConsent(insecureCopy(config), afterHttpsFailed = true))
                } else backTo(keepOnFailure, e.error)
            } catch (e: Exception) {
                screen = backTo(keepOnFailure, ProviderError.BAD_RESPONSE)
            }
        }
    }

    private suspend fun backTo(keepOnFailure: Boolean, error: ProviderError?): Screen {
        val saved = if (keepOnFailure) repo.savedSummary() else null
        return if (saved != null) Screen.Ready(saved, error) else Screen.Setup(error)
    }

    /**
     * A playlist file instead of a link (where the system has a file picker): the file picked is
     * checked, copied into the app's own storage and connected like any provider.
     */
    fun chooseFile() {
        val pick = dev.hew7.tv.ui.Device.pickPlaylistFile ?: return
        viewModelScope.launch {
            val file = pick() ?: return@launch
            val config = try {
                repo.importPlaylist(file)
            } catch (e: ProviderException) {
                return@launch fail(e.error)
            }
            start(config, offerHttpFallback = false)
        }
    }

    private fun fail(error: ProviderError) {
        screen = Screen.Setup(error)
    }

    private fun clearTyped() {
        password = ""
        playlist = ""
        mac = ""
        serial = ""
        deviceId = ""
        deviceId2 = ""
        signature = ""
    }

    private fun clearAll() {
        clearTyped()
        mode = Mode.LOGIN
        server = ""
        username = ""
        packageName = ""
        portal = ""
        servers.clear()
        servers += ""
    }

    // Addresses never contain spaces, but TV keyboards add them (after a word, at the end), so they go.
    private fun parse(text: String): ProviderUrl? =
        (ProviderUrl.parse(text.filterNot { it.isWhitespace() }, defaultScheme = "https") as? UrlCheck.Valid)?.url

    private fun isSecure(config: ProviderConfig): Boolean = when (config) {
        is ProviderConfig.Xtream -> config.server.isSecure
        is ProviderConfig.M3u -> parse(config.playlist.reveal())?.isSecure == true
        is ProviderConfig.Stalker -> config.portal.isSecure
        // Nothing is fetched to load it.
        is ProviderConfig.LocalPlaylist -> true
    }

    private fun insecureCopy(config: ProviderConfig): ProviderConfig = when (config) {
        is ProviderConfig.Xtream -> ProviderConfig.Xtream(config.server.asInsecure(), config.username, config.password, allowInsecure = true)
        is ProviderConfig.M3u -> ProviderConfig.M3u(
            Secret(parse(config.playlist.reveal())?.asInsecure()?.full() ?: config.playlist.reveal()),
            allowInsecure = true,
        )
        is ProviderConfig.Stalker -> config.copy(portal = config.portal.asInsecure(), allowInsecure = true)
        is ProviderConfig.LocalPlaylist -> ProviderConfig.LocalPlaylist(config.fileId, config.name, allowInsecure = true)
    }

    private companion object {
        val FALLBACK_ERRORS = setOf(ProviderError.CANNOT_CONNECT, ProviderError.TIMEOUT)
    }
}
