package dev.hew7.tv.data

import dev.hew7.tv.platform.AppInfo
import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.RequestPolicy
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.provider.ProviderError
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * The single HTTP stack. Catalog downloads, video and logos all go through clients built from
 * [base], each with a policy interceptor, so no part of the app can open a connection the
 * [RequestPolicy] wouldn't allow. Nothing is cached to disk except logos (see ImageLoading).
 */
object Network {
    val USER_AGENT = "Hew7TV/${AppInfo.versionName}"

    val base: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true) // still checked hop by hop by the policy interceptors
        .cache(null)
        .build()

    /**
     * The first check runs before any connection is opened; the second runs again on every redirect
     * hop (after connecting, but before a single byte of the request is sent).
     */
    fun guarded(policy: RequestPolicy, origin: () -> String?): OkHttpClient =
        base.newBuilder()
            .addInterceptor(PolicyInterceptor(policy, origin))
            .addNetworkInterceptor(PolicyInterceptor(policy, origin))
            .dns(GuardedDns(origin))
            .build()
}

/**
 * The home-network rule again, on the address a name actually leads to: the policy only sees the
 * name, and a provider could use a name (or a short form such as "127.1") that leads into the home
 * network. A name another host sent the TV to may lead there only when that host is there too.
 */
class GuardedDns(private val origin: () -> String?, private val resolve: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val found = resolve.lookup(hostname)
        val from = origin()
        if (from == null || from == hostname || found.none(::isHomeAddress)) return found
        val fromHome = RequestPolicy.isLocalAddress(from) ||
            runCatching { resolve.lookup(from).any(::isHomeAddress) }.getOrDefault(false)
        if (!fromHome) throw PolicyBlocked(ProviderError.REDIRECT_BLOCKED)
        return found
    }

    companion object {
        /** The device itself, the home network, link-local and carrier-grade NAT addresses. */
        fun isHomeAddress(a: InetAddress): Boolean {
            if (a.isLoopbackAddress || a.isAnyLocalAddress || a.isSiteLocalAddress || a.isLinkLocalAddress) return true
            val b = a.address
            return when (a) {
                is Inet4Address -> (b[0].toInt() and 0xff) == 100 && (b[1].toInt() and 0xff) in 64..127
                is Inet6Address -> (b[0].toInt() and 0xfe) == 0xfc // fc00::/7
                else -> false
            }
        }
    }
}

class PolicyBlocked(val error: ProviderError) : IOException(error.name)

/** Runs before every request that actually goes out, redirects included. */
class PolicyInterceptor(private val policy: RequestPolicy, private val origin: () -> String?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val target = (ProviderUrl.parse(chain.request().url.toString()) as? UrlCheck.Valid)?.url
            ?: throw PolicyBlocked(ProviderError.INVALID_ADDRESS)
        val originHost = origin() ?: target.host
        return when (val d = policy.check(target, originHost)) {
            RequestPolicy.Decision.Allowed -> chain.proceed(chain.request())
            is RequestPolicy.Decision.Blocked -> throw PolicyBlocked(
                if (d.reason == RequestPolicy.BlockReason.NOT_ENCRYPTED) ProviderError.NOT_ENCRYPTED else ProviderError.REDIRECT_BLOCKED,
            )
        }
    }
}
