package dev.hew7.tv.core.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RequestPolicyTest {
    private fun url(s: String) = assertIs<UrlCheck.Valid>(ProviderUrl.parse(s)).url

    @Test
    fun plainHttpOnlyForAgreedHosts() {
        val policy = RequestPolicy(setOf("tv.example.com"))
        assertEquals(RequestPolicy.Decision.Allowed, policy.check(url("http://tv.example.com/x"), null))
        assertEquals(RequestPolicy.Decision.Allowed, policy.check(url("https://other.com/x"), null))
        assertEquals(
            RequestPolicy.Decision.Blocked(RequestPolicy.BlockReason.NOT_ENCRYPTED),
            policy.check(url("http://other.com/x"), null),
        )
    }

    @Test
    fun internetProviderCannotRedirectIntoTheHomeNetwork() {
        val policy = RequestPolicy(emptySet())
        assertEquals(
            RequestPolicy.Decision.Blocked(RequestPolicy.BlockReason.REDIRECT_TO_LOCAL_NETWORK),
            policy.check(url("https://192.168.1.1/admin"), "tv.example.com"),
        )
        // A home media server may redirect within the home network.
        assertEquals(RequestPolicy.Decision.Allowed, policy.check(url("https://192.168.1.20/x"), "192.168.1.10"))
    }

    @Test
    fun recognisesLocalAddresses() {
        listOf("localhost", "127.0.0.1", "10.0.0.5", "172.16.0.1", "172.31.255.255", "192.168.0.20", "169.254.1.1",
            "[::1]", "[fe80::1]", "[fd00::1]", "[::ffff:192.168.1.1]", "printer.local").forEach {
            assertTrue(RequestPolicy.isLocalAddress(it), it)
        }
        listOf("8.8.8.8", "172.32.0.1", "example.com", "[2001:db8::1]", "1.2.3").forEach {
            assertFalse(RequestPolicy.isLocalAddress(it), it)
        }
    }
}
