package dev.hew7.tv.data

import dev.hew7.tv.platform.AppInfo
import dev.hew7.tv.core.net.Fetcher
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.RequestPolicy
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.net.limit
import dev.hew7.tv.core.provider.ProviderError
import dev.hew7.tv.core.provider.ProviderException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.Request
import okio.BufferedSource
import okio.GzipSource
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Downloads provider lists through the guarded [Network] stack, size-capped while they stream.
 * It runs the request on the calling thread, so callers must already be on a background thread.
 */
class OkHttpFetcher(private val policy: RequestPolicy) : Fetcher {

    override suspend fun <T> fetch(url: ProviderUrl, maxBytes: Long, unpackedMaxBytes: Long?, headers: Map<String, String>, read: (BufferedSource) -> T): T {
        val client = Network.guarded(policy) { url.host }.newBuilder().callTimeout(20, TimeUnit.MINUTES).build()
        // OkHttp asks for gzip and unpacks it itself; the size cap applies to the unpacked data,
        // so a small compressed "bomb" can't expand past it.
        val request = Request.Builder().url(url.full()).header("User-Agent", Network.USER_AGENT)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        val call = client.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                // Debug builds only (and release builds strip all logging): status and host, never the address.
                AppInfo.log(TAG, "HTTP ${response.code} from ${response.request.url.host}")
                when (response.code) {
                    in 200..299 -> Unit
                    401 -> throw ProviderException(ProviderError.WRONG_LOGIN)
                    // Cloudflare's own block page: the provider never saw the request, so it says nothing about the login.
                    403 -> throw ProviderException(if (isCloudflareBlock(response)) ProviderError.TURNED_AWAY else ProviderError.WRONG_LOGIN)
                    else -> throw ProviderException(ProviderError.SERVER_ERROR)
                }
                val body = response.body
                if (body.contentLength() > maxBytes) throw ProviderException(ProviderError.TOO_LARGE)
                val source = limit(body.source(), maxBytes)
                // A .gz file (not HTTP compression, which OkHttp already handled) is unpacked here, with its own cap.
                return if (unpackedMaxBytes != null && isGzip(source)) read(limit(GzipSource(source), unpackedMaxBytes)) else read(source)
            }
        } catch (e: ProviderException) {
            throw e
        } catch (e: PolicyBlocked) {
            throw ProviderException(e.error)
        } catch (e: UnknownServiceException) {
            throw ProviderException(ProviderError.NOT_ENCRYPTED)
        } catch (e: InterruptedIOException) {
            throw ProviderException(ProviderError.TIMEOUT)
        } catch (e: SSLException) {
            throw ProviderException(ProviderError.CANNOT_CONNECT, e)
        } catch (e: IOException) {
            throw ProviderException(ProviderError.CANNOT_CONNECT, e)
        } finally {
            cancelHandle?.dispose()
        }
    }

    override suspend fun landing(url: ProviderUrl, headers: Map<String, String>): ProviderUrl {
        val client = Network.guarded(policy) { url.host }.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()
        val request = Request.Builder().url(url.full()).header("User-Agent", Network.USER_AGENT)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        try {
            client.newCall(request).execute().use { response ->
                // The body isn't read: only the address the redirects led to matters.
                return (ProviderUrl.parse(response.request.url.toString()) as? UrlCheck.Valid)?.url ?: url
            }
        } catch (e: PolicyBlocked) {
            throw ProviderException(e.error)
        } catch (e: InterruptedIOException) {
            throw ProviderException(ProviderError.TIMEOUT)
        } catch (e: IOException) {
            throw ProviderException(ProviderError.CANNOT_CONNECT, e)
        }
    }

    /** Cloudflare's block page ("Attention Required!") rather than an answer from the provider. */
    private fun isCloudflareBlock(response: okhttp3.Response): Boolean =
        response.header("cf-mitigated") != null ||
            (response.header("Server").equals("cloudflare", ignoreCase = true) && response.header("Content-Type").orEmpty().startsWith("text/html"))

    private fun isGzip(source: BufferedSource): Boolean =
        source.request(2) && source.buffer[0] == 0x1f.toByte() && source.buffer[1] == 0x8b.toByte()

    private companion object {
        const val TAG = "Hew7TV.net"
    }
}
