package dev.hew7.tv.core.provider

import dev.hew7.tv.core.net.ProviderUrl
import dev.hew7.tv.core.net.RequestPolicy
import dev.hew7.tv.core.net.UrlCheck
import dev.hew7.tv.core.security.Secret
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs

class StreamAddressTest {
    private fun url(s: String) = assertIs<UrlCheck.Valid>(ProviderUrl.parse(s)).url
    private val xtream = ProviderConfig.Xtream(url("https://tv.example.com:8443"), Secret("me@home"), Secret("p/ss word"), false)

    @Test
    fun buildsEncodedXtreamAddresses() {
        assertEquals(
            "https://tv.example.com:8443/live/me%40home/p%2Fss%20word/101.ts",
            StreamAddress.of(xtream, StreamLocator.Xtream(ContentKind.LIVE, "101", null)).full(),
        )
        assertEquals(
            "https://tv.example.com:8443/movie/me%40home/p%2Fss%20word/7.mkv",
            StreamAddress.of(xtream, StreamLocator.Xtream(ContentKind.MOVIE, "7", "mkv")).full(),
        )
        assertFalse(StreamAddress.of(xtream, StreamLocator.Xtream(ContentKind.LIVE, "101", null)).toString().contains("p%2Fss"))
    }

    @Test
    fun rejectsTamperedIds() {
        assertFailsWith<IllegalArgumentException> { StreamAddress.of(xtream, StreamLocator.Xtream(ContentKind.LIVE, "../../x", null)) }
    }

    @Test
    fun mediaConsentAllowsHttpEverywhere() {
        val strict = RequestPolicy(setOf("tv.example.com"))
        val agreed = RequestPolicy(setOf("tv.example.com"), cleartextEverywhere = true)
        assertIs<RequestPolicy.Decision.Blocked>(strict.check(url("http://cdn.example.net/1.ts"), null))
        assertEquals(RequestPolicy.Decision.Allowed, agreed.check(url("http://cdn.example.net/1.ts"), null))
        // Consent never opens the home network to an internet provider.
        assertIs<RequestPolicy.Decision.Blocked>(agreed.check(url("http://192.168.1.1/"), "cdn.example.net"))
    }
}
