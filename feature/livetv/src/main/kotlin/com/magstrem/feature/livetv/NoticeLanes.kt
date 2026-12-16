package com.magstrem.feature.livetv

/**
 * Where notices go across the top of the player, so they never cover the score bug (top left) or the live stats
 * card (top right). All values in dp from the player's top left. Pure, so the rules are unit-tested.
 */
internal object NoticeLanes {
    const val MARGIN = 32f
    const val GAP = 16f
    /** Narrower than this, a notice would wrap into a tall column: it goes under the score bug instead. */
    const val MIN_WIDTH = 360f
    const val BELOW = 12f

    /** What is already up there. */
    data class Box(val left: Float, val right: Float, val bottom: Float)

    /** The strip notices are centred in: insets from either side and from the top. */
    data class Lane(val start: Float, val end: Float, val top: Float)

    /**
     * Beside the score bug, left of the stats card; else under the score bug (still left of the stats card); and only
     * when even that is too narrow, under both across the full width.
     */
    fun place(width: Float, top: Float, score: Box?, stats: Box?): Lane {
        val start = score?.let { it.right + GAP } ?: MARGIN
        val end = stats?.let { width - it.left + GAP } ?: MARGIN
        fun below(vararg boxes: Box?) = maxOf(top, boxes.filterNotNull().maxOfOrNull { it.bottom + BELOW } ?: top)
        return when {
            width - start - end >= MIN_WIDTH -> Lane(start, end, top)
            width - MARGIN - end >= MIN_WIDTH -> Lane(MARGIN, end, below(score))
            else -> Lane(MARGIN, MARGIN, below(score, stats))
        }
    }
}
