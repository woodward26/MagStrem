package com.magstrem.feature.settings

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.data.RestoreSummary
import org.junit.Test

class RestoreMessageTest {
    private fun summary(saved: Int, waiting: Int) = RestoreSummary(1, 0, 0, 0, 0, saved, waiting)

    @Test fun `a backup without My list says nothing about it`() {
        assertThat(myListLine(summary(0, 0), "restore the backup again")).isEmpty()
    }

    @Test fun `titles back, and titles waiting for their source, are counted in words`() {
        assertThat(myListLine(summary(1, 0), "restore the backup again")).isEqualTo(" 1 title back on My list.")
        assertThat(myListLine(summary(3, 2), "receive again")).isEqualTo(
            " 3 titles back on My list; 2 titles more come back once their media server, share or add-on is added here and you receive again.",
        )
    }
}
