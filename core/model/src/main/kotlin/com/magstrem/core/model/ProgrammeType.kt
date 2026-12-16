package com.magstrem.core.model

/**
 * The broad kind of a programme, for the guide's optional soft colours. Taken only from what the guide data says
 * (its categories) or, when the guide gives none that fit, from the name of the channel's group ("UK | Sports",
 * "Kids"). Never guessed from the title: a programme the data says nothing about gets no colour.
 */
enum class ProgrammeType(val label: String) {
    SPORT("Sport"),
    NEWS("News"),
    FILM("Films"),
    KIDS("Kids"),
    FACTUAL("Factual"),
    SHOWS("Shows"),
}

object ProgrammeTypes {
    // Checked in this order, so "Sports news" is sport, "Children's film" is kids and "Movie / Drama" is a film.
    // Whole words only (letters on either side do not match), in the languages guide data most often comes in.
    // XMLTV feeds built from DVB data use the standard content names ("Movie / Drama", "News / Current affairs",
    // "Children's / Youth programmes", "Education / Science / Factual topics", "Show / Game show").
    private val rules: List<Pair<ProgrammeType, Regex>> = listOf(
        ProgrammeType.SPORT to words(
            "sport", "sports", "deporte", "deportes", "deportivo", "esporte", "esportes", "sportif", "sportive",
            "football", "soccer", "fútbol", "futbol", "calcio", "rugby", "cricket", "tennis", "golf", "boxing", "wrestling",
            "nba", "nfl", "nhl", "mlb", "mls", "ufc", "mma", "f1", "motorsport", "motorsports", "racing", "basketball",
            "hockey", "baseball", "athletics", "cycling", "olympic", "olympics", "darts", "snooker",
        ),
        ProgrammeType.KIDS to words(
            "kids", "kid", "children", "children's", "childrens", "child", "youth", "cartoon", "cartoons", "animation",
            "animated", "kinder", "kinderprogramm", "jeunesse", "enfants", "infantil", "infantiles", "niños", "ninos",
            "bambini", "ragazzi", "family",
        ),
        ProgrammeType.NEWS to words(
            "news", "current affairs", "weather", "nachrichten", "noticias", "notícias", "noticiero", "informativo",
            "informativos", "actualités", "actualites", "information", "journal", "telegiornale", "notiziario",
        ),
        ProgrammeType.FILM to words(
            "movie", "movies", "film", "films", "cinema", "cine", "spielfilm", "spielfilme", "película", "pelicula",
            "películas", "peliculas", "filme", "filmes", "kino",
        ),
        ProgrammeType.FACTUAL to words(
            "documentary", "documentaries", "docu", "docs", "documentaire", "documentaires", "documental", "documentales",
            "documentário", "dokumentation", "doku", "factual", "science", "nature", "history", "education", "educational",
            "wildlife", "documentario", "reportage",
        ),
        ProgrammeType.SHOWS to words(
            "series", "serie", "séries", "show", "shows", "entertainment", "comedy", "drama", "sitcom", "soap", "reality",
            "talk", "game show", "quiz", "music", "musik", "música", "musica", "musique", "lifestyle", "magazine", "variety",
            "divertissement", "unterhaltung", "entretenimiento", "intrattenimento", "serien", "telenovela", "fiction",
        ),
    )

    /** The kind of a programme with [categories], on a channel in the group [group]; null when neither says. */
    fun of(categories: List<String>, group: String? = null): ProgrammeType? =
        categories.firstNotNullOfOrNull { ofName(it) } ?: group?.let { ofName(it) }

    /** The kind a single category or group name stands for, or null. */
    fun ofName(name: String): ProgrammeType? {
        if (name.isBlank()) return null
        return rules.firstOrNull { (_, re) -> re.containsMatchIn(name) }?.first
    }

    private fun words(vararg w: String): Regex =
        Regex("(?<![\\p{L}\\p{N}])(" + w.joinToString("|") { Regex.escape(it) } + ")(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
}
