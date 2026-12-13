package dev.hew7.tv.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import dev.hew7.tv.BuildConfig
import java.security.MessageDigest

/**
 * Reads Hew7's current look (light or dark, and its font) so Hew7 TV can match it.
 *
 * Any app could install a provider claiming to be Hew7's, so before reading, Hew7 TV checks that
 * the provider belongs to the package dev.hew7.launcher AND that the package is signed with Hew7's
 * own certificate (pinned below). Whatever comes back is still only accepted from a fixed list of
 * values. If anything doesn't check out, Hew7 TV simply uses its own theme.
 */
object Hew7Link {
    const val PACKAGE = "dev.hew7.launcher"
    private const val AUTHORITY = "dev.hew7.launcher.appearance"
    private val URI: Uri = "content://$AUTHORITY/appearance".toUri()

    /** SHA-256 of Hew7's release signing certificate (public; see apksigner verify --print-certs). */
    private const val RELEASE_CERT = "a272184728f0c9db7f8bb180754ab8f2907a8b96e7f5242794938840a906d2f3"

    /** The development machine's debug certificate, trusted by debug builds only. */
    private const val DEBUG_CERT = "bc629c89200535b095a744b62e25047f237a2a6a2dde2c32d54af45dd926e9a2"

    /** The fonts Hew7 offers, which Hew7 TV bundles too. */
    val FONTS = setOf("SYSTEM", "NUNITO", "INTER", "POPPINS", "OUTFIT", "MANROPE", "QUICKSAND", "LEXEND", "DM_SANS")

    /** Call off the main thread. */
    fun read(context: Context): Hew7Status {
        val pm = context.packageManager
        val provider = runCatching { pm.resolveContentProvider(AUTHORITY, 0) }.getOrNull()
        val installed = runCatching { pm.getPackageInfo(PACKAGE, 0) }.isSuccess
        if (!installed) return Hew7Status.Unavailable
        if (!isGenuine(pm)) return Hew7Status.NotTrusted
        // The authority must belong to Hew7 itself, not to some other app that registered it first.
        if (provider == null) return Hew7Status.Unavailable
        if (provider.packageName != PACKAGE) return Hew7Status.NotTrusted
        return runCatching {
            context.contentResolver.query(URI, null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                val theme = c.getString(c.getColumnIndexOrThrow("theme"))
                val font = c.getString(c.getColumnIndexOrThrow("font"))
                if (theme !in setOf("LIGHT", "DARK")) return@use null
                Hew7Look(dark = theme == "DARK", font = font?.takeIf { it in FONTS } ?: "MANROPE")
            }
        }.getOrNull()?.let { Hew7Status.Ok(it) } ?: Hew7Status.Unavailable
    }

    private fun trustedCerts(): List<String> = if (BuildConfig.DEBUG) listOf(RELEASE_CERT, DEBUG_CERT) else listOf(RELEASE_CERT)

    @Suppress("DEPRECATION")
    private fun isGenuine(pm: PackageManager): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Also honours certificate rotation: a newer key that Hew7 proves it rotated to.
            return trustedCerts().any { hex -> pm.hasSigningCertificate(PACKAGE, hexToBytes(hex), PackageManager.CERT_INPUT_SHA256) }
        }
        val sigs = runCatching { pm.getPackageInfo(PACKAGE, PackageManager.GET_SIGNATURES).signatures }.getOrNull()
        // Older Android: every signer must be a trusted one (no extra signers allowed).
        return !sigs.isNullOrEmpty() && sigs.all { sha256(it.toByteArray()) in trustedCerts() }
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String) = ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
