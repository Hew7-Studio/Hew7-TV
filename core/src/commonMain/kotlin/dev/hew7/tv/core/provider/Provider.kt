package dev.hew7.tv.core.provider

import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.security.Secret

/** How to reach the viewer's TV service. Logins are [Secret]s, so they never print by accident. */
sealed interface ProviderConfig {
    /** True when the viewer explicitly agreed to use this provider without encryption. */
    val allowInsecure: Boolean

    /** An Xtream Codes style service: server address plus username and password. */
    class Xtream(
        val server: ProviderUrl,
        val username: Secret,
        val password: Secret,
        override val allowInsecure: Boolean,
    ) : ProviderConfig {
        override fun toString() = "Xtream(server=$server, username=$username, password=$password)"
    }

    /** An M3U playlist link. The whole link is a [Secret]: providers put the login inside it. */
    class M3u(
        val playlist: Secret,
        override val allowInsecure: Boolean,
    ) : ProviderConfig {
        override fun toString() = "M3u(playlist=$playlist)"
    }

    /**
     * A Stalker (Ministra) portal: the portal address and the MAC address the provider registered
     * the subscription to. The MAC works like a password, so it is a [Secret] too.
     */
    class Stalker(
        val portal: ProviderUrl,
        val mac: Secret,
        override val allowInsecure: Boolean,
        /**
         * The device identity a MAG box also sends, when the provider registered specific values;
         * null means made from the MAC. Each one is checked by [StalkerIdentity.clean].
         */
        val serial: Secret? = null,
        val deviceId: Secret? = null,
        val deviceId2: Secret? = null,
        val signature: Secret? = null,
        /** The MAG model to sign in as first (one of [StalkerClient.MODEL_NAMES]); null tries the newest first. */
        val model: String? = null,
    ) : ProviderConfig {
        /** This portal with another address, http choice or box model, the same MAC and identity. */
        fun copy(portal: ProviderUrl = this.portal, allowInsecure: Boolean = this.allowInsecure, model: String? = this.model) =
            Stalker(portal, mac, allowInsecure, serial, deviceId, deviceId2, signature, model)

        override fun toString() = "Stalker(portal=$portal, mac=$mac)"
    }

    /**
     * A playlist file the viewer picked on the device (a USB stick, Downloads, a PC folder). It's
     * copied into the app's own storage when picked, as [fileId]; [name] is the file's name, shown in
     * Settings. Nothing is fetched to load it, so there's no connection to secure.
     */
    class LocalPlaylist(
        val fileId: String,
        val name: String,
        /** The viewer agreed that the channels it lists may come over plain http (as for a link). */
        override val allowInsecure: Boolean = false,
    ) : ProviderConfig {
        init {
            require(isFileId(fileId)) { "bad playlist file id" }
        }

        override fun toString() = "LocalPlaylist($name)"

        companion object {
            /** A copy's id: 24 lower-case hex digits, made by the app, so it can only name its own file. */
            fun isFileId(id: String) = id.length == 24 && id.all { it in '0'..'9' || it in 'a'..'f' }
        }
    }
}

enum class ContentKind { LIVE, MOVIE, SERIES }

data class Category(
    val kind: ContentKind,
    val id: String,
    val name: String,
    val order: Int,
    /** The category this one sits in, when the provider says so (Xtream's parent_id). */
    val parentId: String? = null,
    /** Marked for adults by the provider (a portal's "censored"): locked behind the parental PIN. */
    val adult: Boolean = false,
)

/** Where to play an item from. Xtream items store only ids, so no login is ever saved with them. */
sealed interface StreamLocator {
    data class Xtream(val kind: ContentKind, val streamId: String, val extension: String?) : StreamLocator

    /** A full address from an M3U playlist. It may contain the login: never log or display it. */
    class Direct(val url: ProviderUrl) : StreamLocator {
        override fun toString() = "Direct($url)"
    }

    /**
     * A Stalker portal's play command for an item (and, for a series, the episode number). The
     * portal turns it into a short-lived address at play time. Any MAC inside was replaced with
     * [StalkerMac.PLACEHOLDER] before saving, so no login is stored with the catalog.
     */
    class Stalker(
        val kind: ContentKind,
        val cmd: String,
        val episode: Int? = null,
        /**
         * Newer portals keep the playable command one level down, in a title's files: the film (or
         * series) and, for an episode, its season and episode, to ask for those files at play time.
         */
        val movieId: String? = null,
        val seasonId: String? = null,
        val episodeId: String? = null,
        /** A past programme from the portal's TV Archive ([cmd] then names it). */
        val archive: Boolean = false,
    ) : StreamLocator {
        override fun toString() = "Stalker($kind)"
    }

    /**
     * A past programme from a channel's archive (see [CatchUp]): the channel's own locator, the
     * programme's times (seconds since 1970), the Xtream server's time zone, or a playlist's rule.
     * Made at play time from the guide; never stored.
     */
    class CatchUp(val live: StreamLocator, val start: Long, val stop: Long, val zone: String?, val rule: String?) : StreamLocator {
        override fun toString() = "CatchUp($start)"
    }

    /** A recording kept on this device, by its id; played from the file, never from the provider. */
    class Recorded(val id: String) : StreamLocator {
        override fun toString() = "Recorded($id)"
    }
}

data class CatalogItem(
    val kind: ContentKind,
    val id: String,
    val name: String,
    val number: Int?,
    /** A checked http/https logo or poster address, or null. */
    val image: String?,
    val categoryId: String?,
    val epgId: String?,
    /** Null for a series; its episodes are fetched when the series is opened. */
    val stream: StreamLocator?,
    val year: String?,
    val rating: String?,
    /** When the provider added it (seconds since 1970), for "newest first"; null when not given. */
    val added: Long? = null,
    /** A live channel's archive, in days (0 when there's no catch-up). */
    val archiveDays: Int = 0,
    /** A playlist channel's catch-up rule (CatchUp.rule), or null. */
    val catchUp: String? = null,
)

/** Receives a provider's catalog as it is parsed, one entry at a time. */
interface CatalogSink {
    fun category(category: Category)
    fun item(item: CatalogItem)
}

data class AccountInfo(
    val status: String?,
    /** An Xtream server's time zone (its catch-up times are in it), when it gives a valid one. */
    val timezone: String? = null,
    /** Unix seconds, or null for no expiry. */
    val expiresAt: Long?,
    val maxConnections: Int?,
    /**
     * A portal's switched-on sections, as MAG boxes know them ("tv", "vclub", "radio"…; see
     * StalkerClient.SECTIONS), or null when the provider doesn't say (Xtream, playlists).
     */
    val sections: List<String>? = null,
)

data class LoadSummary(
    val live: Int,
    val movies: Int,
    val series: Int,
    val categories: Int,
    /** Entries left out because they were broken or used an unsupported address. */
    val skipped: Int,
    val account: AccountInfo?,
    /** Where this provider publishes its TV guide. May contain the login: never log or show it. */
    val guideSources: List<ProviderUrl> = emptyList(),
)

/** What the loader is doing now, for the progress screen. */
data class LoadProgress(val step: LoadStep, val count: Int)

enum class LoadStep { CHECKING_ACCOUNT, LIVE, MOVIES, SERIES, PLAYLIST, SAVING }

/** Everything that can go wrong, phrased for the viewer by the app. */
enum class ProviderError {
    INVALID_ADDRESS,
    NOT_ENCRYPTED,
    REDIRECT_BLOCKED,
    CANNOT_CONNECT,
    TIMEOUT,
    WRONG_LOGIN,
    ACCOUNT_NOT_ACTIVE,
    ACCOUNT_EXPIRED,
    NOT_A_PLAYLIST,
    BAD_RESPONSE,
    TOO_LARGE,
    TOO_MANY_ITEMS,
    SERVER_ERROR,
    /** A protection service in front of the provider (Cloudflare) refused the app, before the provider itself. */
    TURNED_AWAY,
    /** No portal answered at the address, its usual paths or where it forwards to. */
    NOT_A_PORTAL,
}

class ProviderException(val error: ProviderError, cause: Throwable? = null) : Exception(error.name, cause)
