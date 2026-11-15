package com.magstrem.core.mpv

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** The surface mpv draws into; the player is attached while the surface exists and detached when it goes. */
@Composable
fun MpvVideo(player: MpvPlayer, modifier: Modifier = Modifier) {
    val callback = remember(player) {
        object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = player.attachSurface(holder.surface)
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = player.surfaceSize(width, height)
            override fun surfaceDestroyed(holder: SurfaceHolder) = player.detachSurface()
        }
    }
    var view: SurfaceView? = null
    AndroidView(factory = { ctx -> SurfaceView(ctx).also { v -> v.holder.addCallback(callback); view = v } }, modifier = modifier)
    DisposableEffect(player) { onDispose { view?.holder?.removeCallback(callback) } }
}
