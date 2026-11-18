package com.magstrem.core.model

/**
 * A row the viewer made on Movies or TV Shows by merging add-on catalog rows: one name, the titles of every
 * [members] row interleaved (first of each, then second of each…), each title once. The member rows stop showing
 * on their own while they are part of it. [id] is "custom:<n>"; [type] is the tab it lives on.
 */
data class CustomRow(val id: String, val type: VodContentType, val title: String, val members: List<String>) {
    companion object {
        const val PREFIX = "custom:"
        private const val FIELD = '\u001F'
        private const val MEMBER = '\u001E'

        /** One row per line; fields and members split by control characters no title or catalog id carries. */
        fun encode(rows: List<CustomRow>): String = rows.joinToString("\n") { r ->
            listOf(r.id, r.type.name, clean(r.title), r.members.joinToString(MEMBER.toString())).joinToString(FIELD.toString())
        }

        fun decode(text: String?): List<CustomRow> = text.orEmpty().lineSequence().mapNotNull { line ->
            val f = line.split(FIELD)
            if (f.size != 4 || !f[0].startsWith(PREFIX)) return@mapNotNull null
            val type = VodContentType.entries.firstOrNull { it.name == f[1] } ?: return@mapNotNull null
            CustomRow(f[0], type, f[2], f[3].split(MEMBER).filter { it.isNotBlank() })
        }.filter { it.members.isNotEmpty() }.toList()

        /** Titles are typed by the viewer: no line breaks or separators, at most 40 characters. */
        fun clean(title: String): String =
            title.filterNot { it == '\n' || it == '\r' || it == FIELD || it == MEMBER }.trim().take(40)

        /** A fresh id not used by [existing]. */
        fun nextId(existing: List<CustomRow>): String {
            val used = existing.mapNotNull { it.id.removePrefix(PREFIX).toIntOrNull() }.toSet()
            return PREFIX + (generateSequence(1) { it + 1 }.first { it !in used })
        }
    }
}

/** Row order and merged rows of one tab. */
data class RowLayout(val order: List<String> = emptyList(), val custom: List<CustomRow> = emptyList()) {
    companion object {
        /**
         * [rows] (by id) in the viewer's [order]: rows named in it first, in that order; rows it does not name
         * (new ones, or none chosen yet) after them in their own order. Ids in [order] that no longer exist are skipped.
         */
        fun <T> arrange(rows: List<T>, order: List<String>, id: (T) -> String): List<T> {
            if (order.isEmpty()) return rows
            val byId = rows.associateBy(id)
            val placed = order.mapNotNull { byId[it] }.distinct()
            val placedIds = placed.map(id).toSet()
            return placed + rows.filter { id(it) !in placedIds }
        }

        /** [ids] with [target] moved by [delta] places (clamped); unchanged when [target] is not in it. */
        fun move(ids: List<String>, target: String, delta: Int): List<String> {
            val i = ids.indexOf(target)
            if (i < 0) return ids
            val j = (i + delta).coerceIn(0, ids.lastIndex)
            if (i == j) return ids
            return ids.toMutableList().apply { add(j, removeAt(i)) }
        }

        /** Titles of several rows interleaved: the first of each, then the second of each…, each once by [key]. */
        fun <T, K> interleave(lists: List<List<T>>, key: (T) -> K): List<T> {
            val seen = HashSet<K>()
            val out = ArrayList<T>()
            val max = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until max) for (l in lists) l.getOrNull(i)?.let { if (seen.add(key(it))) out += it }
            return out
        }
    }
}
