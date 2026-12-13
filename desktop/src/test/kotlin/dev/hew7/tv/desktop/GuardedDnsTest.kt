package dev.hew7.tv.desktop

import dev.hew7.tv.data.GuardedDns
import dev.hew7.tv.data.PolicyBlocked
import okhttp3.Dns
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class GuardedDnsTest {
    // Made-up names and documentation addresses only; nothing is looked up on the real network.
    private val table = mapOf(
        "provider.example" to "203.0.113.10",
        "sneaky.example" to "192.168.1.1",
        "loop.example" to "127.0.0.1",
        "nas.example" to "192.168.1.20",
        "cdn.example" to "198.51.100.7",
    )
    private val fake = Dns { name -> listOf(InetAddress.getByName(table[name] ?: error("unknown $name"))) }

    @Test
    fun anInternetProviderCantSendTheTvToAHomeAddressByName() {
        val dns = GuardedDns({ "provider.example" }, fake)
        assertFailsWith<PolicyBlocked> { dns.lookup("sneaky.example") }
        assertFailsWith<PolicyBlocked> { dns.lookup("loop.example") }
    }

    @Test
    fun ordinaryInternetAddressesPass() {
        val dns = GuardedDns({ "provider.example" }, fake)
        assertEquals("198.51.100.7", dns.lookup("cdn.example").single().hostAddress)
    }

    @Test
    fun aProviderOnTheHomeNetworkMayStayThere() {
        assertEquals(1, GuardedDns({ "nas.example" }, fake).lookup("sneaky.example").size)
        assertEquals(1, GuardedDns({ "192.168.1.20" }, fake).lookup("sneaky.example").size)
        // The provider's own name, and a request with no origin, are what the viewer set up.
        assertEquals(1, GuardedDns({ "nas.example" }, fake).lookup("nas.example").size)
        assertEquals(1, GuardedDns({ null }, fake).lookup("sneaky.example").size)
    }

    @Test
    fun homeAddressRanges() {
        listOf("127.0.0.1", "10.1.2.3", "172.16.0.1", "192.168.0.1", "169.254.1.1", "100.64.0.1", "0.0.0.0", "::1", "fe80::1", "fd00::1")
            .forEach { assertTrue(GuardedDns.isHomeAddress(InetAddress.getByName(it)), it) }
        listOf("8.8.8.8", "203.0.113.10", "100.128.0.1", "2001:db8::1")
            .forEach { assertFalse(GuardedDns.isHomeAddress(InetAddress.getByName(it)), it) }
    }
}
