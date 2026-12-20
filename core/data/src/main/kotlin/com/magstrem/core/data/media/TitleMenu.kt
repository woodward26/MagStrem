package com.magstrem.core.data.media

import com.magstrem.core.model.MediaItem
import com.magstrem.core.model.WatchProgress
import javax.inject.Inject
import javax.inject.Singleton

/** What the quick menu of a title card can do. */
enum class TitleAction { MY_LIST, WATCHED, FORGET, DETAILS }

/** The quick menu of one card (hold OK, or the Menu key): what is true of the title when it opened. */
data class TitleActions(val rowId: String, val item: MediaItem, val saved: Boolean, val watched: Boolean) {
    /** The entries, in order, with their labels; pure, so it is unit-tested. */
    val entries: List<Pair<TitleAction, String>>
        get() = buildList {
            if (MyListRepository.canSave(item)) add(TitleAction.MY_LIST to if (saved) "Remove from My list" else "Add to My list")
            if (item.isPlayable) add(TitleAction.WATCHED to if (watched) "Mark unwatched" else "Mark watched")
            if (rowId == CONTINUE_ROW) add(TitleAction.FORGET to "Remove from Continue watching")
            add(TitleAction.DETAILS to "Details")
        }

    companion object {
        /** The row id of Continue watching, wherever it is shown: its titles can be taken off it. */
        const val CONTINUE_ROW = "continue"
    }
}

/** Opens and carries out a title card's quick menu, the same on Home and on the Movies and TV Shows pages. */
@Singleton
class TitleMenu @Inject constructor(
    private val myList: MyListRepository,
    private val progress: ProgressRepository,
) {
    /** The menu for [item] with what is true of it now (on My list, watched). */
    suspend fun open(rowId: String, item: MediaItem): TitleActions {
        val saved = myList.isSaved(item.key)
        val watched = runCatching { progress.resolve(item) }.getOrNull()?.completed ?: (item.progress?.completed == true)
        return TitleActions(rowId, item, saved, watched)
    }

    /**
     * Does [action] ([TitleAction.DETAILS] is the screen's to do). Returns the title's watch state after
     * [TitleAction.WATCHED], so a row can show it at once.
     */
    suspend fun act(a: TitleActions, action: TitleAction): WatchProgress? {
        when (action) {
            TitleAction.MY_LIST -> myList.toggle(a.item)
            TitleAction.WATCHED -> {
                progress.markWatched(a.item, watched = !a.watched)
                return runCatching { progress.resolve(a.item) }.getOrNull()
            }
            TitleAction.FORGET -> progress.remove(a.item.key)
            TitleAction.DETAILS -> Unit
        }
        return null
    }
}
