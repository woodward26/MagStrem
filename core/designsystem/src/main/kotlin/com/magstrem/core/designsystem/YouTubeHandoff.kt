package com.magstrem.core.designsystem

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * YouTube videos are never played inside the app (no web view, no embedded player): they open in the TV's YouTube
 * app, else its browser. Returns the words to show when neither is installed, or null when one opened.
 */
object YouTubeHandoff {
    fun open(context: Context, videoId: String, what: String = "This video"): String? {
        val intents = listOf("vnd.youtube:$videoId", "https://www.youtube.com/watch?v=$videoId").map {
            Intent(Intent.ACTION_VIEW, Uri.parse(it)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        for (i in intents) if (runCatching { context.startActivity(i) }.isSuccess) return null
        return "$what is on YouTube, and this TV has no YouTube app or browser to open it."
    }
}
