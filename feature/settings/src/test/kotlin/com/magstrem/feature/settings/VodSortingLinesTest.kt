package com.magstrem.feature.settings

import com.google.common.truth.Truth.assertThat
import com.magstrem.core.model.VodContentClassifier
import com.magstrem.core.model.VodRaw
import com.magstrem.core.model.VodSourceKind
import org.junit.Test

class VodSortingLinesTest {
    @Test fun `diagnostics lines count movies, shows and defaulted titles per source, by name`() {
        // Counts are filled by classifying; the keys are source ids.
        val before = VodContentClassifier.stats.keys.toSet()
        VodContentClassifier.classify(VodRaw(VodSourceKind.XTREAM, "A film", endpoint = "get_vod_streams", sourceKey = "9001"))
        VodContentClassifier.classify(VodRaw(VodSourceKind.XTREAM, "A show", endpoint = "get_series", sourceKey = "9001"))
        VodContentClassifier.classify(VodRaw(VodSourceKind.SMB, "home video", sourceKey = "9002"))
        val stats = VodContentClassifier.stats.filterKeys { it !in before }
        val lines = vodSortingLines(stats, mapOf("9001" to "Provider", "9002" to "NAS"))
        assertThat(lines).containsExactly("NAS" to "1 movies\u20030 shows\u20031 sorted as movies by default", "Provider" to "1 movies\u20031 shows").inOrder()
        assertThat(vodSortingLines(stats, emptyMap()).map { it.first }).containsExactly("Source 9001", "Source 9002")
    }
}
