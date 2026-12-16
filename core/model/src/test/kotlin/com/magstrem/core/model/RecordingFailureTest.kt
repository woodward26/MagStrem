package com.magstrem.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecordingFailureTest {
    @Test fun `provider answers become their likely cause, keeping the code`() {
        assertThat(RecordingFailure.explain("HTTP 403")).startsWith("The provider refused the stream (HTTP 403).")
        assertThat(RecordingFailure.explain("HTTP 403")).contains("connections")
        assertThat(RecordingFailure.explain("HTTP 401")).contains("username and password")
        assertThat(RecordingFailure.explain("HTTP 404")).contains("Refresh the playlist")
        assertThat(RecordingFailure.explain("HTTP 509")).contains("connections your subscription allows")
        assertThat(RecordingFailure.explain("HTTP 503")).isEqualTo("The provider's server had a problem (HTTP 503). Try again later.")
        assertThat(RecordingFailure.explain("HTTP 418")).isEqualTo("The provider answered with an error (HTTP 418).")
    }

    @Test fun `network trouble and full storage are put in plain words`() {
        assertThat(RecordingFailure.explain("timeout")).contains("stopped answering in time")
        assertThat(RecordingFailure.explain("Read timed out")).contains("stopped answering in time")
        assertThat(RecordingFailure.explain("Unable to resolve host \"[host]\": No address associated with hostname")).contains("could not be found")
        assertThat(RecordingFailure.explain("Failed to connect to [host]")).startsWith("Could not connect")
        assertThat(RecordingFailure.explain("unexpected end of stream on [url]")).contains("dropped")
        assertThat(RecordingFailure.explain("Storage is full")).contains("Save recordings to")
        assertThat(RecordingFailure.explain("No data was received")).contains("sent nothing")
    }

    @Test fun `an early stop keeps its cause, and anything unknown is shown as stored`() {
        assertThat(RecordingFailure.explain("Incomplete: HTTP 403")).startsWith("Stopped early: The provider refused the stream")
        assertThat(RecordingFailure.explain(RecordingFailureFixtures.INTERRUPTED)).isEqualTo(RecordingFailureFixtures.INTERRUPTED)
        assertThat(RecordingFailure.explain("Something odd")).isEqualTo("Something odd")
        assertThat(RecordingFailure.explain(null)).isNull()
        assertThat(RecordingFailure.explain("  ")).isNull()
    }
}

private object RecordingFailureFixtures {
    const val INTERRUPTED = "Interrupted: the app was stopped during the recording"
}
