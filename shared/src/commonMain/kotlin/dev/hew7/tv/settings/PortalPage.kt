package dev.hew7.tv.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.hew7.tv.core.provider.stalker.PortalAccount
import dev.hew7.tv.core.provider.stalker.PortalLanguage
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.ui.Kicker
import dev.hew7.tv.ui.Text
import dev.hew7.tv.ui.Tokens
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * A MAG portal's own settings, as a MAG box has them: Account info (plan, account number, how long
 * it runs), the portal's language, and the device identity it knows this app by. Read from the
 * portal when the page opens; nothing here is saved by Hew7 TV.
 */
@Composable
internal fun ColumnScope.PortalPage(repo: ProviderRepository, onReload: () -> Unit) {
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf<PortalAccount?>(null) }
    var languages by remember { mutableStateOf<List<PortalLanguage>?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        // The portal's own answer, else the expiry saved when the lists last loaded.
        val saved = repo.expiries()[repo.currentProfile()]
        account = repo.portalAccount()?.let { a -> if (a.expiresAt == null && saved != null) PortalAccount(a.plan, a.accountNumber, saved) else a }
            ?: saved?.let { PortalAccount(null, null, it) }
        languages = repo.portalLanguages()
        loaded = true
    }

    Kicker(tr("Account"))
    val a = account
    when {
        !loaded -> Body(tr("Asking the portal…"))
        a == null || (a.plan == null && a.accountNumber == null && a.expiresAt == null) -> Body(tr("The portal doesn't share account details."))
        else -> {
            a.plan?.let { Line(tr("Plan"), it) }
            a.accountNumber?.let { Line(tr("Account number"), it) }
            a.expiresAt?.let { at ->
                val days = ((at * 1000 - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
                Line(tr("Active until"), DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at * 1000)) + " · " + tr("{} days left", days))
            }
        }
    }

    Spacer(Modifier.height(6.dp))
    Kicker(tr("Portal language"))
    val langs = languages.orEmpty()
    if (loaded && langs.isEmpty()) Body(tr("The portal offers one language only."))
    else if (langs.isNotEmpty()) {
        Body(tr("The language the portal names its categories and titles in."))
        for (line in langs.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (lang in line) Choice(lang.name, selected = lang.selected) {
                scope.launch {
                    note = if (repo.setPortalLanguage(lang.code)) {
                        languages = langs.map { PortalLanguage(it.code, it.name, it.code == lang.code) }
                        tr("Saved. Refresh the content to see the new names.")
                    } else tr("The portal didn't accept that language.")
                }
            }
        }
        note?.let { Text(it, color = Tokens.Accent, fontSize = 12.sp) }
        if (note != null) Choice(tr("Refresh Content"), selected = true, onClick = onReload)
    }

    Spacer(Modifier.height(6.dp))
    Kicker(tr("Device"))
    repo.portalIdentity()?.let { p ->
        Line(tr("Portal"), p.portal.host)
        // Only the end of the MAC: it works like a password, so it's never shown whole.
        Line(tr("MAC address"), "••:••:••:••:" + p.mac.reveal().takeLast(5))
        Line(tr("Device identity"), if (p.serial == null && p.deviceId == null) tr("Made from the MAC, as a MAG box does") else tr("Set by your provider"))
    }
    BoxModel(repo, onReload)
}

/**
 * Which MAG box Hew7 TV says it is. Automatic tries the newest first and falls back to older ones
 * the portal will take; a chosen model goes first, with the same fallback.
 */
@Composable
private fun ColumnScope.BoxModel(repo: ProviderRepository, onReload: () -> Unit) {
    var chosen by remember { mutableStateOf(repo.portalIdentity()?.model) }
    var inUse by remember { mutableStateOf<String?>(null) }
    var changed by remember { mutableStateOf(false) }
    LaunchedEffect(chosen) { inUse = repo.portalModelInUse() }

    Spacer(Modifier.height(6.dp))
    Kicker(tr("Box model"))
    Body(tr("The MAG box Hew7 TV says it is. Automatic tries the newest first, then older ones if the portal refuses."))
    inUse?.let { Line(tr("In use"), it) }
    val options = listOf<String?>(null) + dev.hew7.tv.core.provider.stalker.StalkerClient.MODEL_NAMES
    for (line in options.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (model in line) Choice(model ?: tr("Automatic"), selected = model == chosen) {
            if (model != chosen) {
                repo.setPortalModel(model)
                chosen = model
                changed = true
            }
        }
    }
    if (changed) {
        Text(tr("Saved. Refresh the content to sign in as this box."), color = Tokens.Accent, fontSize = 12.sp)
        Choice(tr("Refresh Content"), selected = true, onClick = onReload)
    }
}

@Composable
private fun Line(label: String, value: String) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(label, color = Tokens.Muted, fontSize = 12.sp)
    Text(value, color = Tokens.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
}
