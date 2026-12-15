package com.magstrem.core.data.media

import com.magstrem.core.model.MediaSourceInfo
import com.magstrem.core.model.MediaSourceType
import com.magstrem.core.model.RowLayout
import com.magstrem.core.model.VodContentType

/**
 * The sources the Movies or TV Shows tab lists on its left panel (and opens on the first of), in the viewer's order
 * (Settings → Add-ons → Order of sources): providers, servers and add-ons alike.
 */
object TabSources {
    /**
     * [all] in [order] (ids named there first, the rest after in the order they were added), without the ones the
     * viewer switched off for [type] ("sourceId:TYPE" in [excluded]) and without add-ons that have no catalog of that
     * type ([addonTypes] gives each add-on's catalog types; an add-on that could not be read stays listed, so a
     * passing outage never hides it).
     */
    fun arrange(
        all: List<MediaSourceInfo>,
        order: List<Long>,
        excluded: Set<String>,
        type: VodContentType,
        addonTypes: Map<Long, Set<VodContentType>?> = emptyMap(),
    ): List<MediaSourceInfo> = RowLayout.arrange(all, order.map { it.toString() }) { it.id.toString() }
        .filter { "${it.id}:${type.name}" !in excluded }
        .filter { it.type != MediaSourceType.ADDON || addonTypes[it.id]?.contains(type) != false }
}
