package dev.hew7.tv.data

import coil3.PlatformContext
import okio.Path
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.RequestPolicy
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.ProviderError
import okhttp3.Interceptor

/**
 * Loads channel logos and posters through the guarded network: the same encryption rules as the
 * provider, no requests into the home network unless the provider itself lives there, and images
 * larger than any logo needs are refused before they're downloaded.
 */
object ImageLoading {

    private const val MAX_IMAGE_BYTES = 4L * 1024 * 1024

    /** [cacheDir] is this system's app cache folder (never backed up); logos are kept under it. */
    fun create(context: PlatformContext, cacheDir: Path, repo: ProviderRepository): ImageLoader {
        val providerIsLocal = repo.providerIsLocal()
        val client = Network.guarded(repo.mediaPolicy()) { null }.newBuilder()
            // Some image hosts refuse OkHttp's generic identity, so say who we are, as for video.
            .addInterceptor(Interceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", Network.USER_AGENT).build())
            })
            .addNetworkInterceptor(Interceptor { chain ->
                val url = (ProviderUrl.parse(chain.request().url.toString()) as? UrlCheck.Valid)?.url
                    ?: throw PolicyBlocked(ProviderError.INVALID_ADDRESS)
                if (!providerIsLocal && RequestPolicy.isLocalAddress(url.host)) throw PolicyBlocked(ProviderError.REDIRECT_BLOCKED)
                val response = chain.proceed(chain.request())
                if (response.body.contentLength() > MAX_IMAGE_BYTES) {
                    response.close()
                    throw PolicyBlocked(ProviderError.TOO_LARGE)
                }
                response
            })
            .build()
        return ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            // Logos aren't private, and caching them saves the provider's bandwidth. App cache only, never backed up.
            .diskCache { DiskCache.Builder().directory(cacheDir / "logos").maxSizeBytes(64L * 1024 * 1024).build() }
            .crossfade(true)
            .build()
    }
}
