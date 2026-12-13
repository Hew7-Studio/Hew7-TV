package dev.hew7.tv.setup

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Semaphore
import dev.hew7.tv.data.PackageServers
import dev.hew7.tv.ui.Device
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.SecureRandom

/**
 * Sign in from a phone: for a few minutes the TV serves one small form on the home network, and a
 * phone on the same Wi-Fi (scanning the QR code) types the provider's details there instead of on
 * the remote. Nothing goes through the internet or any outside server.
 *
 * Kept tight on purpose:
 *  - listens only on the TV's home-network address (never on all addresses), on a random port;
 *  - answers only addresses on the home network, and only at a random, unguessable path;
 *  - one form, one use: it stops after the details arrive, after [LIFETIME_MS] if no phone opened it
 *    (or [OPENED_LIFETIME_MS] after one did, so a long form isn't cut off while it's being typed), or
 *    after too many wrong requests; requests are size- and time-limited, and only a few are handled
 *    at once (each on its own, so a browser's idle spare connection can't hold up or end the page);
 *  - the page has no scripts and asks the browser not to keep or share it.
 * What arrives only fills in the setup form on the TV: nothing connects until Connect is pressed there.
 */
class PhoneSignIn(private val onReceived: (Received) -> Unit) {

    /** What the phone sent: a [mode] and its fields (the others are empty). */
    class Received(
        val mode: SetupViewModel.Mode,
        val server: String = "",
        val username: String = "",
        val password: String = "",
        val playlist: String = "",
        val portal: String = "",
        val mac: String = "",
        /** A portal's device identity, when the provider gave specific values. */
        val serial: String = "",
        val deviceId: String = "",
        val deviceId2: String = "",
        val signature: String = "",
        /** A package's name and its server addresses, main first. */
        val packageName: String = "",
        val servers: List<String> = emptyList(),
    ) {
        override fun toString() = "Received($mode)"
    }

    private val token = buildString { val r = SecureRandom(); repeat(TOKEN_LENGTH) { append(TOKEN_CHARS[r.nextInt(TOKEN_CHARS.length)]) } }
    @Volatile private var server: ServerSocket? = null
    @Volatile private var stopped = false
    private val wrong = AtomicInteger()

    /** Set by the one request whose details are passed on; any later one is turned away. */
    private val delivered = AtomicBoolean(false)

    /** Connections being handled now, at most [MAX_CLIENTS]. */
    private val clients = Semaphore(MAX_CLIENTS)

    /** When it stops listening; moved once, when a phone first opens the page. */
    @Volatile private var ends = 0L
    @Volatile private var opened = false

    /** True while the page can still be reached (until the details arrive, or its time runs out). */
    val running: Boolean get() = !stopped

    /** Starts listening; returns the address to open on the phone, or null when the TV isn't on a home network. */
    fun start(): String? {
        val host = homeAddress() ?: return null
        val socket = ServerSocket()
        socket.reuseAddress = false
        socket.bind(InetSocketAddress(host, 0), 4)
        socket.soTimeout = 1000
        server = socket
        ends = System.currentTimeMillis() + LIFETIME_MS
        Thread({
            try {
                while (!stopped && System.currentTimeMillis() < ends) {
                    val client = try { socket.accept() } catch (e: SocketTimeoutException) { continue }
                    if (!clients.tryAcquire()) { runCatching { client.close() }; continue }
                    // Each connection on its own: a browser opens spare ones it may never use, and one of
                    // those timing out must not stop the page (or keep the real request waiting).
                    Thread({
                        try {
                            client.use { handle(it) }
                        } catch (e: Exception) {
                            // That connection failed or went quiet; the page carries on.
                        } finally {
                            clients.release()
                        }
                    }, "hew7-phone-sign-in-client").apply { isDaemon = true }.start()
                }
            } catch (e: Exception) {
                // Closed by stop(), or the network went away: either way, done.
            } finally {
                stop()
            }
        }, "hew7-phone-sign-in").apply { isDaemon = true }.start()
        return "http://${host.hostAddress}:${socket.localPort}/$token"
    }

    fun stop() {
        stopped = true
        runCatching { server?.close() }
        server = null
    }

    private fun handle(client: Socket) {
        client.soTimeout = 10_000
        val from = client.inetAddress
        if (!(from.isSiteLocalAddress || from.isLinkLocalAddress || from.isLoopbackAddress)) return
        val input = BufferedInputStream(client.getInputStream())
        val head = readHead(input) ?: return
        val lines = head.split("\r\n")
        val parts = lines.first().split(' ')
        if (parts.size < 3) return
        val (method, path) = parts[0] to parts[1]
        val out = client.getOutputStream()
        if (path != "/$token") {
            if (wrong.incrementAndGet() > MAX_WRONG) stopped = true
            respond(out, 404, "Not found")
            return
        }
        when (method) {
            "GET" -> {
                if (!opened) {
                    opened = true
                    ends = System.currentTimeMillis() + OPENED_LIFETIME_MS
                }
                respond(out, 200, page(FORM))
            }
            "POST" -> {
                val length = lines.firstOrNull { it.startsWith("content-length:", ignoreCase = true) }
                    ?.substringAfter(':')?.trim()?.toIntOrNull()
                if (length == null || length !in 1..MAX_BODY) { respond(out, 413, "Too large"); return }
                val body = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(body, read, length - read)
                    if (n < 0) return
                    read += n
                }
                val received = parse(body.decodeToString())
                if (received == null) { respond(out, 200, page(FORM_AGAIN)); return }
                if (!delivered.compareAndSet(false, true)) { respond(out, 200, page(SENT)); return }
                respond(out, 200, page(SENT))
                stop()
                onReceived(received)
            }
            else -> respond(out, 405, "Not allowed")
        }
    }

    private fun parse(body: String): Received? {
        val fields = body.split('&').mapNotNull { pair ->
            val k = pair.substringBefore('=', "")
            if (k.isEmpty()) null else k to runCatching { URLDecoder.decode(pair.substringAfter('='), "UTF-8") }.getOrDefault("").take(MAX_FIELD)
        }.toMap()
        fun f(name: String) = fields[name].orEmpty().trim()
        return when (f("type")) {
            "login" -> if (f("server").isEmpty() || f("username").isEmpty()) null
                else Received(SetupViewModel.Mode.LOGIN, server = f("server"), username = f("username"), password = fields["password"].orEmpty())
            "playlist" -> if (f("playlist").isEmpty()) null else Received(SetupViewModel.Mode.PLAYLIST, playlist = f("playlist"))
            "portal" -> if (f("portal").isEmpty() || f("mac").isEmpty()) null else Received(
                SetupViewModel.Mode.PORTAL, portal = f("portal"), mac = f("mac"),
                serial = idField(f("serial")), deviceId = idField(f("device_id")), deviceId2 = idField(f("device_id2")), signature = idField(f("signature")),
            )
            "package" -> {
                val servers = (1..PackageServers.MAX).map { f("server$it") }.filter { it.isNotEmpty() }.distinct()
                if (f("name").isEmpty() || servers.isEmpty() || f("username").isEmpty() || fields["password"].isNullOrEmpty()) null
                else Received(
                    SetupViewModel.Mode.PACKAGE, username = f("username"), password = fields["password"].orEmpty(),
                    packageName = f("name"), servers = servers,
                )
            }
            else -> null
        }
    }

    /** Request line and headers, up to the blank line; null if longer than [MAX_HEAD]. */
    private fun readHead(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var last4 = 0
        while (buf.size() < MAX_HEAD) {
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) return buf.toString("ISO-8859-1").trimEnd()
        }
        return null
    }

    private fun respond(out: java.io.OutputStream, status: Int, body: String) {
        val bytes = body.encodeToByteArray()
        val reason = when (status) { 200 -> "OK"; 404 -> "Not Found"; 405 -> "Method Not Allowed"; else -> "Payload Too Large" }
        val head = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            // No scripts, no outside resources, not kept, not shared, not framed.
            "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'\r\n" +
            "Cache-Control: no-store\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.encodeToByteArray())
        out.write(bytes)
        out.flush()
    }

    companion object {
        const val LIFETIME_MS = 5 * 60_000L
        private const val OPENED_LIFETIME_MS = 20 * 60_000L
        private const val TOKEN_LENGTH = 12
        private const val TOKEN_CHARS = "abcdefghijkmnpqrstuvwxyz23456789" // gitleaks:allow (the letters a one-time code is drawn from, not a secret)
        private const val MAX_WRONG = 20
        private const val MAX_CLIENTS = 4
        private const val MAX_HEAD = 8 * 1024
        private const val MAX_BODY = 16 * 1024
        private const val MAX_FIELD = 8192

        /**
         * The TV's (or PC's) IPv4 address on the home network (Wi-Fi or Ethernet), if it has one. A PC
         * may also have virtual adapters (Hyper-V, WSL, VPNs) that a phone can't reach: those are left
         * out by name, and of what remains, home routers' usual 192.168.x.x range comes first.
         */
        private fun homeAddress(): InetAddress? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual && !it.isPointToPoint && !looksVirtual(it) }
                .sortedBy { if (it.name.startsWith("eth") || it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .filter { it is Inet4Address && it.isSiteLocalAddress }
                .minByOrNull { a -> val b = a.address; if (b[0] == 192.toByte() && b[1] == 168.toByte()) 0 else 1 }
        }.getOrNull()

        private val VIRTUAL = listOf("virtual", "hyper-v", "vethernet", "wsl", "vmware", "vpn", "tap", "tun", "wireguard", "tailscale", "zerotier", "docker")

        private fun looksVirtual(i: NetworkInterface): Boolean {
            val name = "${i.name} ${i.displayName}".lowercase()
            return VIRTUAL.any { it in name }
        }

        /** The Hew7 TV logo (the sunrise in a TV), drawn inline: the page loads nothing from anywhere. */
        private const val LOGO = """<svg class="logo" viewBox="20 22 68 64" aria-hidden="true"><rect x="20" y="22" width="68" height="64" rx="16" fill="#191B23"/>
<g fill="none" stroke-linecap="round"><path d="M30,30h48a6,6 0 0 1 6 6v30a6,6 0 0 1-6 6h-48a6,6 0 0 1-6-6v-30a6,6 0 0 1 6-6z M44,80h20" stroke="#fff" stroke-width="3.5" stroke-linejoin="round"/>
<g stroke-width="1.7"><path d="M35,63A19,19 0 0 1 73,63" stroke="#FF4D4D"/><path d="M37.4,63A16.6,16.6 0 0 1 70.6,63" stroke="#FF9F43"/><path d="M39.8,63A14.2,14.2 0 0 1 68.2,63" stroke="#FECA57"/>
<path d="M42.2,63A11.8,11.8 0 0 1 65.8,63" stroke="#1DD1A1"/><path d="M44.6,63A9.4,9.4 0 0 1 63.4,63" stroke="#48DBFB"/><path d="M47,63A7,7 0 0 1 61,63" stroke="#54A0FF"/><path d="M49.4,63A4.6,4.6 0 0 1 58.6,63" stroke="#A55EEA"/></g></g>
<path d="M34,64.2h40a1,1 0 0 1 0 2h-40a1,1 0 0 1 0-2z" fill="#fff"/></svg>"""

        /** Every page: the Hew7 TV header, then [content]; light or dark as the phone is set. No scripts. */
        private fun page(content: String) = """<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1"><meta name="referrer" content="no-referrer">
<meta name="color-scheme" content="light dark"><title>Hew7 TV</title><style>
:root{--bg:#EEEBE5;--card:#FBFAF7;--text:#211F1D;--muted:#5C5850;--line:#D9D4CA;--field:#fff;--accent:#6A40CF}
@media (prefers-color-scheme:dark){:root{--bg:#121319;--card:#1D1F28;--text:#F2EFF8;--muted:#A9A4B8;--line:#33364A;--field:#262936;--accent:#8B6BF2}}
body{margin:0;background:var(--bg);color:var(--text);font:16px/1.45 system-ui,sans-serif}
main{max-width:520px;margin:0 auto;padding:18px 16px 36px}
header{display:flex;align-items:center;gap:12px;margin:4px 0 18px}.logo{width:48px;height:48px;flex:none}
.brand{font-size:20px;font-weight:800}.brand small{display:block;font-size:13px;font-weight:600;color:var(--muted)}
.bands{height:4px;border-radius:4px;margin:-6px 0 18px;background:linear-gradient(90deg,#FF4D4D,#FF9F43,#FECA57,#1DD1A1,#48DBFB,#54A0FF,#A55EEA)}
h1{font-size:23px;margin:0 0 6px}p{color:var(--muted);margin:0 0 16px}
details.way{background:var(--card);border:1px solid var(--line);border-radius:18px;margin:0 0 12px}
details.way>summary{list-style:none;cursor:pointer;padding:16px 18px;font-weight:800;font-size:17px;display:flex;justify-content:space-between;align-items:center}
details.way>summary::-webkit-details-marker{display:none}details.way>summary::after{content:"+";color:var(--accent);font-size:22px}
details.way[open]>summary::after{content:"\2013"}.sub{display:block;font-size:13px;font-weight:500;color:var(--muted)}
form{padding:0 18px 18px}label{display:block;font-size:13px;font-weight:700;color:var(--muted);margin:10px 0 4px}
input{box-sizing:border-box;width:100%;font:inherit;padding:12px;border:1px solid var(--line);border-radius:12px;background:var(--field);color:var(--text)}
input:focus{outline:2px solid var(--accent);outline-offset:1px}
button{margin-top:16px;width:100%;font:inherit;font-weight:800;padding:14px;border:0;border-radius:999px;background:var(--accent);color:#fff}
.note{font-size:13px}.add[open]>summary{display:none}.more summary{font-size:14px;font-weight:700;color:var(--accent);margin-top:12px;cursor:pointer}
.done{text-align:center;padding:24px 8px}.tick{width:72px;height:72px;margin:0 auto 14px;border-radius:50%;background:var(--accent);color:#fff;font-size:40px;line-height:72px;font-weight:800}
.steps{text-align:left;background:var(--card);border:1px solid var(--line);border-radius:18px;padding:14px 18px 14px 36px;margin:18px 0;color:var(--text)}
.steps li{margin:4px 0}footer{text-align:center;font-size:12px;color:var(--muted);margin-top:24px}
</style></head><body><main><header>$LOGO<div class="brand">Hew7 TV<small>Sign in from your phone</small></div></header><div class="bands"></div>
$content<footer>Private: this page talks only to your ${Device.noun}, on your home network.</footer></main></body></html>"""

        /**
         * A package's server boxes, the main one first. Each further box sits in a "+ Add server" fold
         * inside the one before, so servers are added one line at a time with no script (the page
         * allows none); the last says that's the most a package can have.
         */
        private val PACKAGE_SERVERS = buildString {
            for (n in 1..PackageServers.MAX) {
                if (n > 1) append("""<details class="more add"><summary>+ Add server</summary>""")
                val label = if (n == 1) "Main server" else "Server $n"
                val hint = if (n == 1) """ placeholder="tv.example.com:8080"""" else ""
                append("""<label for="ps$n">$label</label><input id="ps$n" name="server$n" inputmode="url" autocapitalize="off" autocomplete="off"$hint>""")
            }
            append("""<p class="note">${PackageServers.MAX} servers is the most a package can have.</p>""")
            repeat(PackageServers.MAX - 1) { append("</details>") }
        }

        private val FORMS get() = """
<h1>Add your TV service</h1>
<p>Pick what your provider gave you and fill it in. It goes straight to your ${Device.noun}, then this page stops working.</p>
<details class="way" open><summary><div>Login<span class="sub">Server, username and password</span></div></summary>
<form method="post"><input type="hidden" name="type" value="login">
<label for="s">Server address</label><input id="s" name="server" inputmode="url" autocapitalize="off" autocomplete="off" placeholder="tv.example.com:8080">
<label for="u">Username</label><input id="u" name="username" autocapitalize="off" autocomplete="off">
<label for="pw">Password</label><input id="pw" name="password" type="password" autocomplete="off">
<button>Send to ${Device.noun}</button></form></details>
<details class="way"><summary><div>Playlist link<span class="sub">An M3U address</span></div></summary>
<form method="post"><input type="hidden" name="type" value="playlist">
<label for="pl">M3U link</label><input id="pl" name="playlist" inputmode="url" autocapitalize="off" autocomplete="off" placeholder="https://…">
<button>Send to ${Device.noun}</button></form></details>
<details class="way"><summary><div>Package<span class="sub">One login on up to ${PackageServers.MAX} servers</span></div></summary>
<form method="post"><input type="hidden" name="type" value="package">
<p class="note">Put the main server first, then add the others one by one.</p>
<label for="pn">Package name</label><input id="pn" name="name" autocomplete="off" placeholder="e.g. My TV">
$PACKAGE_SERVERS
<label for="pu">Username</label><input id="pu" name="username" autocapitalize="off" autocomplete="off">
<label for="ppw">Password</label><input id="ppw" name="password" type="password" autocomplete="off">
<button>Send to ${Device.noun}</button></form></details>
<details class="way"><summary><div>Portal<span class="sub">A portal address and MAC</span></div></summary>
<form method="post"><input type="hidden" name="type" value="portal">
<label for="po">Portal address</label><input id="po" name="portal" inputmode="url" autocapitalize="off" autocomplete="off" placeholder="http://portal.example.com/c/">
<label for="m">MAC address</label><input id="m" name="mac" autocapitalize="characters" autocomplete="off" placeholder="00:1A:79:…">
<details class="more"><summary>Device details (only if your provider gave them)</summary>
<label for="sn">Serial number</label><input id="sn" name="serial" autocapitalize="characters" autocomplete="off" maxlength="128">
<label for="d1">Device ID</label><input id="d1" name="device_id" autocapitalize="characters" autocomplete="off" maxlength="128">
<label for="d2">Device ID 2</label><input id="d2" name="device_id2" autocapitalize="characters" autocomplete="off" maxlength="128">
<label for="sg">Signature</label><input id="sg" name="signature" autocapitalize="characters" autocomplete="off" maxlength="128">
</details>
<button>Send to ${Device.noun}</button></form></details>"""

        private val FORM get() = FORMS
        private val FORM_AGAIN get() = "<p><b>Some details were missing.</b> Fill in all the fields of one box (a package's spare servers can stay empty).</p>$FORMS"
        private val SENT get() = """<div class="done"><div class="tick">✓</div><h1>Thank you!</h1>
<p>Your details are on your ${Device.noun} now.</p>
<ol class="steps"><li>Look at your ${Device.noun}.</li><li>Check the details.</li><li>Press <b>Connect</b>.</li></ol>
<p>You can close this page. Enjoy watching with Hew7 TV.</p></div>"""
    }
}

/** A device identity value from the phone form: letters and digits only, or empty. */
private fun idField(text: String): String = dev.hew7.tv.core.provider.stalker.StalkerIdentity.clean(text).orEmpty()
