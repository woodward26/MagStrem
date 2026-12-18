package com.magstrem.data.metadata

import java.text.Normalizer

/** A title reduced to what a metadata search needs. */
data class CleanTitle(val title: String, val year: Int?, val season: Int? = null, val episode: Int? = null)

/**
 * Cleans provider/file names before metadata lookup:
 * `EN - The Matrix (1999) 4K`, `|FR| Le Dîner de Cons`, `The.Matrix.1999.1080p.BluRay.x264-GRP.mkv`,
 * `Breaking Bad S01E02 720p`.
 */
object TitleCleaner {
    private val extension = Regex("""\.(mkv|mp4|avi|m4v|mov|ts|m2ts|wmv|webm|mpg|mpeg|iso)$""", RegexOption.IGNORE_CASE)
    // A bare language tag is upper case ("EN - ", "FR: "): "Thor: Ragnarok" and "Dune: Part Two" keep their first word.
    private val prefix = Regex("""^\s*(?:\|[A-Za-z]{2,4}\||\[[A-Za-z]{2,4}]|[A-Z]{2,4}\s*[-:|])\s+""")
    private val episodeTag = Regex("""\b[Ss](\d{1,2})\s?[Ee](\d{1,3})\b|\b(\d{1,2})x(\d{2,3})\b""")
    private val yearParen = Regex("""[(\[]\s*((?:19|20)\d{2})\s*[)\]]""")
    private val yearBare = Regex("""(?<![\d])((?:19|20)\d{2})(?![\d])""")
    // Subtitle tags providers add to a name: "AR-SUBS", "EN SUB", "Arabic Subs". A bare "sub" stays ("Sub Zero").
    private const val subTag = "(?:ar|en|fr|es|de|it|tr|nl|pt|ru|pl|fa|ku|he|hi|ur|sv|no|da|fi|el|ro|hu|cs|" +
        "arabic|english|french|spanish|german|turkish|persian|kurdish)[- ]?subs?"
    private val releaseNoise = Regex(
        """\b(2160p|1080p|1080i|720p|576p|480p|4k|uhd|fhd|hdr10\+?|hdr|dv|dolby ?vision|web[- ]?dl|webrip|web|bluray|blu-ray|brrip|bdrip|dvdrip|hdtv|remux|x264|x265|h\.?264|h\.?265|hevc|av1|aac|ac3|eac3|dts(-hd)?|truehd|atmos|10bit|proper|repack|extended|unrated|multi|vostfr|subbed|dubbed|subtitled|subtitles|subs|$subTag)\b.*$""",
        RegexOption.IGNORE_CASE,
    )

    fun clean(raw: String): CleanTitle {
        var s = Normalizer.normalize(raw.trim(), Normalizer.Form.NFC).replace(extension, "")
        // Scene names use dots/underscores as spaces.
        if (!s.contains(' ') && (s.count { it == '.' } >= 2 || s.contains('_'))) s = s.replace('.', ' ').replace('_', ' ')
        s = s.replace(prefix, "")

        var season: Int? = null
        var episode: Int? = null
        episodeTag.find(s)?.let { m ->
            season = (m.groupValues[1].ifEmpty { m.groupValues[3] }).toIntOrNull()
            episode = (m.groupValues[2].ifEmpty { m.groupValues[4] }).toIntOrNull()
            s = s.substring(0, m.range.first)
        }

        var year: Int? = null
        yearParen.find(s)?.let { m ->
            year = m.groupValues[1].toInt()
            s = s.removeRange(m.range)
        } ?: yearBare.findAll(s).lastOrNull()?.takeIf { it.range.first > 0 }?.let { m ->
            // A bare year counts only when something precedes it ("1917" alone is a title).
            year = m.groupValues[1].toInt()
            s = s.substring(0, m.range.first)
        }

        s = s.replace(releaseNoise, "")
            .replace(Regex("""[\[(][^\])]*[\])]"""), " ")
            .replace(Regex("""\s+-\s*$"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim(' ', '-', '.', ':', '|')
        return CleanTitle(s.ifEmpty { raw.trim() }, year, season, episode)
    }
}
