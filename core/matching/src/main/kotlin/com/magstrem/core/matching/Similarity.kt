package com.magstrem.core.matching

import kotlin.math.max
import kotlin.math.min

object Similarity {

    /** Jaro-Winkler similarity in [0, 1]. Good for short strings with shared prefixes (channel names). */
    fun jaroWinkler(a: String, b: String, prefixScale: Double = 0.1): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val matchDistance = max(0, max(a.length, b.length) / 2 - 1)
        val aMatches = BooleanArray(a.length)
        val bMatches = BooleanArray(b.length)
        var matches = 0
        for (i in a.indices) {
            val start = max(0, i - matchDistance)
            val end = min(i + matchDistance + 1, b.length)
            for (j in start until end) {
                if (bMatches[j] || a[i] != b[j]) continue
                aMatches[i] = true
                bMatches[j] = true
                matches++
                break
            }
        }
        if (matches == 0) return 0.0
        var transpositions = 0
        var k = 0
        for (i in a.indices) {
            if (!aMatches[i]) continue
            while (!bMatches[k]) k++
            if (a[i] != b[k]) transpositions++
            k++
        }
        val m = matches.toDouble()
        val jaro = (m / a.length + m / b.length + (m - transpositions / 2.0) / m) / 3.0
        var prefix = 0
        while (prefix < min(4, min(a.length, b.length)) && a[prefix] == b[prefix]) prefix++
        return jaro + prefix * prefixScale * (1 - jaro)
    }

    /** Sørensen–Dice coefficient over token sets. */
    fun tokenDice(a: Collection<String>, b: Collection<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val sa = a.toSet()
        val sb = b.toSet()
        val shared = sa.count { it in sb }
        return 2.0 * shared / (sa.size + sb.size)
    }
}
