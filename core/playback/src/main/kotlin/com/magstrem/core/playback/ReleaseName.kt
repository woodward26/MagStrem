package com.magstrem.core.playback

/**
 * Where a film's file was made from ("WEB-DL", "BluRay", "REMUX"), when the file's name says so. Only the last part of
 * an address is looked at: the rest can hold account names and keys, which say nothing about the film.
 */
object ReleaseName {
    /** [text]: what an add-on wrote about the stream, if it came from one. [url]: the address being played. */
    fun of(text: String?, url: String?): String? = (StreamTags.parse(text?.let(::spaced)).release ?: StreamTags.parse(url?.let(::fileName)).release)

    private fun fileName(url: String): String {
        val last = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        return spaced(runCatching { java.net.URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last))
    }

    /** An underscore counts as a letter in a word, so "_BluRay_" would not be found. */
    private fun spaced(s: String) = s.replace('_', ' ')
}
