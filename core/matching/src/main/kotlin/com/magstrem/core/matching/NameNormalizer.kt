package com.magstrem.core.matching

import java.text.Normalizer

/**
 * A channel/programme name reduced to comparable tokens.
 *
 * @property tokens meaningful tokens, lower-case, quality/noise tokens removed, number words → digits.
 * @property compact tokens joined without separators ("bbcone"), robust to spacing differences.
 * @property country lower-case country hint ("uk", "us") from prefixes like "UK:" / "|US|" or suffixes.
 * @property timeshiftHours "+1"-style offset. A "+1" channel is a different channel, not a variant.
 */
data class NormalizedName(
    val tokens: List<String>,
    val compact: String,
    val country: String?,
    val timeshiftHours: Int?,
)

object NameNormalizer {

    /** Common ISO-3166 alpha-2 codes plus aliases seen in IPTV group/name prefixes. */
    private val countries = setOf(
        "uk", "gb", "us", "usa", "ca", "au", "nz", "ie", "de", "at", "ch", "fr", "be", "nl", "lu",
        "es", "pt", "it", "gr", "tr", "pl", "cz", "sk", "hu", "ro", "bg", "rs", "hr", "si", "ba",
        "se", "no", "dk", "fi", "is", "ru", "ua", "by", "il", "ae", "sa", "qa", "eg", "ma", "dz",
        "tn", "in", "pk", "bd", "lk", "cn", "hk", "tw", "jp", "kr", "th", "vn", "ph", "my", "sg",
        "id", "mx", "br", "ar", "cl", "co", "pe", "ve", "za", "ng", "ke", "latam", "ex", "arab",
    )
    private val countryAliases = mapOf("gb" to "uk", "usa" to "us")

    /** Tokens that describe the encoding/quality of a stream rather than its identity. */
    internal val qualityNoise = setOf(
        "sd", "hd", "fhd", "uhd", "qhd", "fullhd", "4k", "8k", "hdr", "hdr10", "dv", "sdr",
        "hevc", "h265", "h264", "x265", "x264", "avc", "av1", "vp9", "mpeg2", "mpeg4",
        "2160p", "1440p", "1080p", "1080i", "720p", "576p", "576i", "480p", "360p",
        "25fps", "30fps", "50fps", "60fps", "fps", "hq", "lq", "low", "high", "raw",
        "backup", "bk", "alt", "alternative", "vip", "premium", "multi", "multiaudio", "mux",
        "geo", "geoblocked", "test", "new", "server", "s1", "s2", "s3", "feed", "link",
    )
    /**
     * The narrower set for telling stream versions of one channel apart ([variantName]): only picture quality, codec,
     * frame rate and backup markers. Words like "Raw", "New", "Geo", "Premium" or "Network" can be the channel's own
     * name, so two channels differing by them stay two channels.
     */
    internal val variantNoise = setOf(
        "sd", "hd", "fhd", "uhd", "qhd", "fullhd", "4k", "8k", "hdr", "hdr10", "dv", "sdr",
        "hevc", "h265", "h264", "x265", "x264", "avc", "av1", "vp9", "mpeg2", "mpeg4",
        "2160p", "1440p", "1080p", "1080i", "720p", "576p", "576i", "480p", "360p",
        "25fps", "30fps", "50fps", "60fps", "fps", "backup", "bk",
    )
    private val stopWords = setOf("tv", "channel", "the", "television", "network")
    private val numberWords = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6",
        "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10", "eleven" to "11", "twelve" to "12",
    )

    private val prefixCountry = Regex("""^\s*(?:\|\s*([A-Za-z]{2,5})\s*\||\[\s*([A-Za-z]{2,5})\s*]|([A-Za-z]{2,5})\s*[:|]|([A-Za-z]{2,5})\s+-\s+)\s*""")
    private val timeshift = Regex("""\+\s?(\d{1,2})(?:\s?h)?\b""")
    private val combiningMarks = Regex("""\p{Mn}+""")
    private val separators = Regex("""[^\p{L}\p{N}]+""")

    /** [normalize] for grouping stream versions: drops only [variantNoise] and keeps every other word. */
    fun variantName(raw: String): NormalizedName = normalize(raw, variantNoise, keepStopWords = true)

    fun normalize(raw: String): NormalizedName = normalize(raw, qualityNoise, keepStopWords = false)

    private fun normalize(raw: String, noise: Set<String>, keepStopWords: Boolean): NormalizedName {
        var text = Normalizer.normalize(raw, Normalizer.Form.NFKD).replace(combiningMarks, "")
        var country: String? = null

        prefixCountry.find(text)?.let { m ->
            val code = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.lowercase()
            if (code != null && code in countries) {
                country = countryAliases[code] ?: code
                text = text.substring(m.range.last + 1)
            }
        }

        var shift: Int? = null
        timeshift.find(text)?.let { m ->
            shift = m.groupValues[1].toIntOrNull()
            text = text.removeRange(m.range)
        }

        val rawTokens = text.lowercase()
            .replace("&", " and ")
            .split(separators)
            .filter { it.isNotEmpty() }
            .map { numberWords[it] ?: it }

        val tokens = ArrayList<String>(rawTokens.size)
        rawTokens.forEachIndexed { i, token ->
            when {
                token in noise -> Unit
                // Trailing country codes ("BBC One UK") become the country hint.
                i == rawTokens.lastIndex && token in countries && rawTokens.size > 1 ->
                    if (country == null) country = countryAliases[token] ?: token
                else -> tokens += token
            }
        }
        val meaningful = if (keepStopWords) tokens else tokens.filter { it !in stopWords }.ifEmpty { tokens }
        return NormalizedName(
            tokens = meaningful,
            compact = meaningful.joinToString(""),
            country = country,
            timeshiftHours = shift,
        )
    }

    /**
     * XMLTV ids are frequently "BBCOne.uk" / "espn.us" / "Sky.Sports.Main.Event.uk".
     * Turns them into a human-ish name plus country so they can be compared to channel names.
     */
    fun normalizeXmltvId(id: String): NormalizedName {
        val parts = id.split('.').filter { it.isNotBlank() }
        var country: String? = null
        val nameParts = if (parts.size > 1 && parts.last().lowercase() in countries) {
            country = parts.last().lowercase().let { countryAliases[it] ?: it }
            parts.dropLast(1)
        } else parts
        // Split camelCase and letter/digit boundaries: "BBCOne" -> "BBC One", "Channel4" -> "Channel 4".
        val spaced = nameParts.joinToString(" ")
            .replace(Regex("""(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])"""), " ")
            .replace(Regex("""(?<=\p{L})(?=\p{N})"""), " ")
        val base = normalize(spaced)
        return base.copy(country = base.country ?: country)
    }
}
