package dev.hew7.tv.core.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ProviderUrlTest {

    private fun ok(s: String, default: String? = null) = assertIs<UrlCheck.Valid>(ProviderUrl.parse(s, default)).url
    private fun bad(s: String, problem: UrlProblem, default: String? = null) =
        assertEquals(UrlCheck.Invalid(problem), ProviderUrl.parse(s, default))

    @Test
    fun acceptsOrdinaryAddresses() {
        val u = ok("https://Example.com:8443/get.php?username=a&password=b")
        assertEquals("example.com", u.host)
        assertEquals(8443, u.port)
        assertEquals("/get.php", u.path)
        assertTrue(u.isSecure)
        assertEquals("https://example.com:8443/get.php?username=a&password=b", u.full())
        ok("http://192.168.1.10:8080")
        ok("http://[::1]:8080/x")
    }

    @Test
    fun assumesHttpsWhenNoSchemeIsTyped() {
        assertEquals("https://tv.example.com", ok("tv.example.com", "https").full())
        assertEquals("https://tv.example.com:8080", ok("tv.example.com:8080", "https").full())
    }

    @Test
    fun rejectsDangerousOrBrokenAddresses() {
        bad("javascript:alert(1)", UrlProblem.UNSUPPORTED_SCHEME, "https")
        bad("file:///data/data/x", UrlProblem.UNSUPPORTED_SCHEME)
        bad("content://x/y", UrlProblem.UNSUPPORTED_SCHEME)
        bad("rtmp://x/live", UrlProblem.UNSUPPORTED_SCHEME)
        bad("https://user:pass@evil.com/", UrlProblem.EMBEDDED_LOGIN)
        bad("https://good.com@evil.com/", UrlProblem.EMBEDDED_LOGIN)
        bad("https://exa mple.com", UrlProblem.BAD_CHARACTERS)
        bad("https://example.com/\u0000", UrlProblem.BAD_CHARACTERS)
        bad("https://exämple.com", UrlProblem.BAD_CHARACTERS)
        bad("https://example.com/#frag", UrlProblem.BAD_CHARACTERS)
        bad("https://example.com/%zz", UrlProblem.BAD_CHARACTERS)
        bad("https://-bad-.com", UrlProblem.BAD_HOST)
        bad("https://", UrlProblem.BAD_HOST)
        bad("https://example.com:0", UrlProblem.BAD_PORT)
        bad("https://example.com:70000", UrlProblem.BAD_PORT)
        bad("https://example.com:+80", UrlProblem.BAD_PORT)
        bad("", UrlProblem.EMPTY)
        bad("https://e.com/" + "a".repeat(9000), UrlProblem.TOO_LONG)
    }

    @Test
    fun printingHidesTheQuery() {
        val u = ok("https://example.com/get.php?password=secret")
        assertFalse(u.toString().contains("secret"))
        assertEquals("https://example.com/…", u.toString())
    }

    @Test
    fun resolveEncodesParameters() {
        val u = ok("https://example.com/base/").resolve("/player_api.php", listOf("username" to "a b&c=d", "password" to "p/ä"))
        assertEquals("https://example.com/base/player_api.php?username=a%20b%26c%3Dd&password=p%2F%C3%A4", u.full())
    }
}
