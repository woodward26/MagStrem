package com.magstrem.data.recording

/**
 * Passes through whole 188-byte MPEG-TS packets only. Bytes before the first sync byte (0x47) are skipped
 * and a trailing partial packet is held back; [reset] drops it when the connection ends, so a reconnect
 * appended to the same file starts on a packet boundary instead of corrupting the next packet.
 */
class TsPacketAligner(private val sink: (ByteArray, Int, Int) -> Unit) {
    private val pending = ByteArray(PACKET)
    private var pendingLen = 0
    private var synced = false
    var droppedBytes = 0L
        private set

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size) {
        var i = offset
        val end = offset + length
        while (i < end) {
            if (!synced) {
                // Need a 0x47 here and, when visible, another one a packet later.
                if (data[i] != SYNC || (i + PACKET < end && data[i + PACKET] != SYNC)) { i++; droppedBytes++; continue }
                synced = true
            }
            if (pendingLen > 0) {
                val take = minOf(PACKET - pendingLen, end - i)
                System.arraycopy(data, i, pending, pendingLen, take)
                pendingLen += take
                i += take
                if (pendingLen == PACKET) {
                    if (pending[0] == SYNC) sink(pending, 0, PACKET) else { synced = false; droppedBytes += PACKET }
                    pendingLen = 0
                }
                continue
            }
            val whole = (end - i) / PACKET * PACKET
            if (whole > 0) {
                // Emit the run of packets up to the first one that lost sync.
                var run = 0
                while (run < whole && data[i + run] == SYNC) run += PACKET
                if (run > 0) sink(data, i, run)
                i += run
                if (run < whole) { synced = false; continue }
            }
            val rest = end - i
            if (rest in 1 until PACKET) {
                System.arraycopy(data, i, pending, 0, rest)
                pendingLen = rest
                i = end
            }
        }
    }

    /** Connection ended: forget the partial packet and resynchronise on the next stream. */
    fun reset() {
        droppedBytes += pendingLen
        pendingLen = 0
        synced = false
    }

    private companion object {
        const val PACKET = 188
        const val SYNC: Byte = 0x47
    }
}
