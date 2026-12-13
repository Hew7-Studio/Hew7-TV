package dev.hew7.tv.desktop

import java.net.Socket
import dev.hew7.tv.setup.PhoneSignIn
import dev.hew7.tv.setup.SetupViewModel
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The phone sign-in page, end to end on this PC's home-network address. Skipped without one. */
class PhoneSignInTest {
    private fun post(address: String, vararg fields: Pair<String, String>): String {
        val body = fields.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val c = URI(address).toURL().openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(body.encodeToByteArray()) }
        return c.inputStream.use { it.readBytes().decodeToString() }
    }

    private fun get(address: String): String = URI(address).toURL().openStream().use { it.readBytes().decodeToString() }

    @Test
    fun aPackageArrivesWithItsServersInOrder() {
        val got = ArrayBlockingQueue<PhoneSignIn.Received>(1)
        val signIn = PhoneSignIn { got.add(it) }
        val address = signIn.start() ?: return
        try {
            val page = get(address)
            assertTrue(">Package<span" in page && "name=\"server10\"" in page && "name=\"server11\"" !in page && "+ Add server" in page)
            val reply = post(
                address, "type" to "package", "name" to "My TV",
                "server1" to "main.example.test:8080", "server2" to "", "server3" to "backup.example.test",
                "server4" to "main.example.test:8080", "server5" to "", "username" to "viewer", "password" to "p&ss word",
            )
            assertTrue("Thank you" in reply)
            val r = assertNotNull(got.poll(5, TimeUnit.SECONDS))
            assertEquals(SetupViewModel.Mode.PACKAGE, r.mode)
            assertEquals("My TV", r.packageName)
            assertEquals(listOf("main.example.test:8080", "backup.example.test"), r.servers)
            assertEquals("viewer", r.username)
            assertEquals("p&ss word", r.password)
        } finally {
            signIn.stop()
        }
    }

    @Test
    fun anOpenedPageIsKeptUntilItsDetailsArrive() {
        val got = ArrayBlockingQueue<PhoneSignIn.Received>(1)
        val signIn = PhoneSignIn { got.add(it) }
        val address = signIn.start() ?: return
        try {
            get(address)
            assertTrue(signIn.running)
            post(address, "type" to "playlist", "playlist" to "https://example.test/list.m3u")
            assertNotNull(got.poll(5, TimeUnit.SECONDS))
            assertTrue(!signIn.running)
        } finally {
            signIn.stop()
        }
    }

    /** A browser's spare connection that never sends anything must not stop the page. */
    @Test
    fun anIdleSpareConnectionDoesNotStopThePage() {
        val got = ArrayBlockingQueue<PhoneSignIn.Received>(1)
        val signIn = PhoneSignIn { got.add(it) }
        val address = signIn.start() ?: return
        val uri = URI(address)
        Socket(uri.host, uri.port).use { idle ->
            try {
                get(address)
                Thread.sleep(11_000) // past the per-connection timeout
                assertTrue(signIn.running)
                post(address, "type" to "playlist", "playlist" to "https://example.test/list.m3u")
                assertNotNull(got.poll(5, TimeUnit.SECONDS))
            } finally {
                signIn.stop()
            }
        }
    }

    @Test
    fun aPackageWithoutAPasswordIsAskedForAgain() {
        val got = ArrayBlockingQueue<PhoneSignIn.Received>(1)
        val signIn = PhoneSignIn { got.add(it) }
        val address = signIn.start() ?: return
        try {
            val reply = post(address, "type" to "package", "name" to "My TV", "server1" to "main.example.test", "username" to "viewer", "password" to "")
            assertTrue("Some details were missing" in reply)
            assertNull(got.poll(300, TimeUnit.MILLISECONDS))
        } finally {
            signIn.stop()
        }
    }
}
