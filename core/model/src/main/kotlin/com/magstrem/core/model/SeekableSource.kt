package com.magstrem.core.model

import java.io.Closeable

/** Random-access byte source for protocols Media3 does not speak natively (e.g. SMB). */
interface SeekableSource : Closeable {
    val length: Long

    /** Reads up to [length] bytes at [position]; returns the count read or -1 at end of file. */
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int
}

/** Opens [SeekableSource]s for custom URIs such as `smb://<sourceId>/<path>`. */
interface SeekableSourceOpener {
    fun canOpen(uri: String): Boolean
    fun open(uri: String): SeekableSource
}
