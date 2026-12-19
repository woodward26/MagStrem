package com.magstrem.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.magstrem.core.designsystem.MagButton
import com.magstrem.core.designsystem.MagColors
import com.magstrem.core.designsystem.SectionTitle
import com.magstrem.core.designsystem.SettingRow
import com.magstrem.core.designsystem.SwitchRow
import com.magstrem.core.designsystem.tvRowGroup
import com.magstrem.core.model.VodContentType
import com.magstrem.core.model.metaLine

/**
 * Settings → Add-ons: everything about add-ons in one place, in the order a viewer needs it. Installed add-ons first
 * (what each one adds, on which tab, in which order, and its rows), then which links play (the provider's or the
 * add-ons'), then the order Movies and TV Shows list their sources in.
 */
internal fun LazyListScope.addonsPane(
    m: MediaSourcesUiState,
    vm: MediaSourcesViewModel,
    onInstall: () -> Unit,
    onEditRows: (VodContentType) -> Unit,
) {
    item(key = "addons-actions") {
        Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MagButton("Install an add-on", onInstall)
            MagButton("Order rows on Movies", { onEditRows(VodContentType.MOVIE) })
            MagButton("Order rows on TV Shows", { onEditRows(VodContentType.SERIES) })
        }
    }

    // ---- Installed add-ons ----
    val addons = m.addons.sortedBy { m.addonOrder.indexOf(it.id).let { i -> if (i < 0) Int.MAX_VALUE else i } }
    item(key = "addons-title") { SectionTitle("Installed add-ons", Modifier.padding(top = 14.dp), note = if (addons.size > 1) "first = preferred" else null) }
    if (addons.isEmpty()) item(key = "addons-empty") {
        Text(
            "No add-ons yet. Install one with its address (https://…/manifest.json, or stremio://…): type it, paste it, or send it " +
                "from your phone. Catalog add-ons add rows to Movies and TV Shows; others find links to play. For a link add-on set up with debrid, " +
                "use the address its configure page gives you: its links then play directly, with no key needed here.",
            style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
        )
    }
    items(addons, key = { "addon-${it.id}" }) { src ->
        val place = m.addonOrder.indexOf(src.id)
        val rows = m.catalogs[src.id].orEmpty()
        val movieRows = rows.count { it.tab == "Movies" }
        val showRows = rows.count { it.tab == "TV Shows" }
        val abilities = m.abilities[src.id]
        val buttons = remember { FocusRequester() }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingRow(
                title = src.name,
                value = if (addons.size > 1) "${place + 1} of ${addons.size}" else null,
                subtitle = addonLine(movieRows, showRows, abilities, src.lastError),
                onClick = {},
                modifier = Modifier.focusProperties { down = buttons },
            )
            Row(Modifier.focusRequester(buttons).tvRowGroup().padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (movieRows > 0) MagButton("Movies: " + if (m.shows(src.id, VodContentType.MOVIE)) "on" else "off", { vm.toggleType(src.id, VodContentType.MOVIE) })
                if (showRows > 0) MagButton("TV Shows: " + if (m.shows(src.id, VodContentType.SERIES)) "on" else "off", { vm.toggleType(src.id, VodContentType.SERIES) })
                if (addons.size > 1) {
                    MagButton("Move up", { vm.moveAddon(src.id, -1) }, enabled = place > 0)
                    MagButton("Move down", { vm.moveAddon(src.id, 1) }, enabled = place in 0 until addons.lastIndex)
                }
                MagButton(if (m.pendingDelete == src.id) "Press again to remove" else "Remove", { vm.delete(src.id) })
            }
            // Each catalog is its own row on its tab.
            rows.forEach { r ->
                SwitchRow(r.name, r.rowId !in m.hiddenRows, { vm.toggleRow(r.rowId) }, Modifier.padding(start = 12.dp), subtitle = "Row on ${r.tab}")
            }
        }
    }

    // ---- Which links play ----
    item(key = "links-title") { SectionTitle("Which links play", Modifier.padding(top = 14.dp)) }
    item(key = "links") {
        SettingRow(
            "Play films and episodes from", m.links.label, vm::cycleLinks,
            subtitle = linksExplained(m.links),
        )
    }
    item(key = "playable") {
        SwitchRow(
            "Only links that play on this TV", m.onlyPlayable, { vm.toggleOnlyPlayable() },
            subtitle = "Hides plain torrent links (sent without debrid) and links that need a web browser. Off: they are listed with what they need.",
        )
    }

    // ---- Order of sources on Movies and TV Shows ----
    val ordered = m.ordered
    if (ordered.size > 1) {
        item(key = "order-title") { SectionTitle("Order of sources on Movies and TV Shows", Modifier.padding(top = 14.dp)) }
        item(key = "order-note") {
            Text(
                "Movies and TV Shows list their sources in this order and open on the first. Put your IPTV provider first to " +
                    "start on its categories, or an add-on first to start on its catalogs.",
                style = MaterialTheme.typography.bodyLarge, color = MagColors.TextSecondary,
            )
        }
        items(ordered, key = { "order-${it.id}" }) { src ->
            val i = ordered.indexOf(src)
            Row(Modifier.tvRowGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text("${i + 1}.  ${src.name}", style = MaterialTheme.typography.titleMedium, color = MagColors.TextPrimary)
                    Text(src.type.label, style = MaterialTheme.typography.bodyMedium, color = MagColors.TextSecondary)
                }
                MagButton("Up", { vm.moveSource(src.id, -1) }, enabled = i > 0)
                MagButton("Down", { vm.moveSource(src.id, 1) }, enabled = i < ordered.lastIndex)
            }
        }
    }
    item(key = "addons-note") {
        Text(
            "Add-ons use the Stremio add-on protocol. They only describe catalogs, links and subtitles; they cannot run code on " +
                "this TV. MagStrem provides no add-ons or content: only add sources you are entitled to use.",
            style = MaterialTheme.typography.bodyMedium, color = MagColors.Mute, modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/** "2 Movies rows  1 TV Shows row  Finds links", with the last error when it failed. */
internal fun addonLine(movieRows: Int, showRows: Int, abilities: com.magstrem.core.data.media.AddonAbilities?, lastError: String?): String {
    val parts = listOfNotNull(
        movieRows.takeIf { it > 0 }?.let { "$it Movies row" + if (it == 1) "" else "s" },
        showRows.takeIf { it > 0 }?.let { "$it TV Shows row" + if (it == 1) "" else "s" },
        "Finds links".takeIf { abilities?.links == true },
        "Subtitles".takeIf { abilities?.subtitles == true },
    ).ifEmpty { listOf(if (abilities == null) "Reading what it offers…" else "Titles and details only") }
    return (parts + listOfNotNull(lastError?.let { "last error: $it" })).metaLine()
}

internal fun linksExplained(links: com.magstrem.core.model.VodLinks): String = when (links) {
    com.magstrem.core.model.VodLinks.PROVIDER_FIRST -> "Your IPTV provider's and servers' copies are listed first; add-on links follow. Play uses the copy you opened. In MultiView, your provider's films and episodes try an add-on link first, so its streams stay free for live channels."
    com.magstrem.core.model.VodLinks.ADDONS_FIRST -> "Links add-ons find are listed first, then your provider's copies. Play still uses the copy you opened. In MultiView, your provider's films and episodes try an add-on link first, so its streams stay free for live channels."
    com.magstrem.core.model.VodLinks.PROVIDER_ONLY -> "Only your IPTV provider and servers: add-ons are not asked for links (their catalogs stay)."
    com.magstrem.core.model.VodLinks.ADDONS_ONLY -> "Only links add-ons find: Play opens the list of links, and MultiView plays add-on links only. Your provider's titles still show on the tabs."
}
