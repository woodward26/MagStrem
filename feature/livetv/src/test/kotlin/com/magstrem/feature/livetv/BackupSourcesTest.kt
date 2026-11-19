package com.magstrem.feature.livetv

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.Channel
import com.magstrem.core.player.PlaybackPhase
import org.junit.Test

class BackupSourcesTest {
    private fun ch(id: Long, playlist: Long) = Channel(
        id = id, playlistId = playlist, remoteId = "r$id", number = id.toInt(), name = "ESPN", categoryId = null, categoryName = null,
        logoUrl = null, tvgId = "espn.us", epgChannelId = null, variantKey = "espn", quality = com.magstrem.core.model.StreamQuality.UNKNOWN,
        isFavorite = false, catchupDays = null,
    )

    private val hd = ch(1, playlist = 1)
    private val backupEntry = ch(2, playlist = 1)
    private val otherProvider = ch(10, playlist = 2)

    @Test fun `a failed stream goes to the next version first, then the same channel in another playlist`() {
        // The HD stream answered 404 (tried): the backup entry of the same playlist comes next.
        assertThat(BackupSources.next(listOf(hd, backupEntry), listOf(otherProvider), tried = setOf(1))).isEqualTo(backupEntry)
        // Both versions failed: the other provider's copy.
        assertThat(BackupSources.next(listOf(hd, backupEntry), listOf(otherProvider), tried = setOf(1, 2))).isEqualTo(otherProvider)
        // Everything tried: nothing, so the error stays on screen instead of looping.
        assertThat(BackupSources.next(listOf(hd, backupEntry), listOf(otherProvider), tried = setOf(1, 2, 10))).isNull()
        assertThat(BackupSources.next(listOf(hd), emptyList(), tried = setOf(1))).isNull()
    }

    @Test fun `stalls - rebuffering 8 s, a first load 12 s, reconnecting 10 s, nothing while playing`() {
        assertThat(BackupSources.patience(PlaybackPhase.BUFFERING)).isEqualTo(8_000L)
        assertThat(BackupSources.patience(PlaybackPhase.LOADING)).isEqualTo(12_000L)
        assertThat(BackupSources.patience(PlaybackPhase.RECOVERING)).isEqualTo(10_000L)
        assertThat(BackupSources.patience(PlaybackPhase.PLAYING)).isNull()
        assertThat(BackupSources.patience(PlaybackPhase.PAUSED)).isNull()
    }
}
