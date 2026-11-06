package com.magstrem.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/**
 * Bridges a blocking, callback-style parser (producer) to suspending batched database writes
 * (consumer) with bounded back-pressure: the parser thread blocks when [capacity] items are queued,
 * so a 100k-entry playlist never sits in memory at once.
 *
 * If the consumer fails, the channel is cancelled and the producer's next send throws; if the caller
 * is cancelled, the producer observes it on its next item.
 */
internal suspend fun <T, R> pipeBatched(
    capacity: Int = 2_048,
    batchSize: Int = 500,
    produce: (emit: (T) -> Unit) -> R,
    consume: suspend CoroutineScope.(batch: List<T>) -> Unit,
): R = coroutineScope {
    val channel = Channel<T>(capacity)
    val callerJob = currentCoroutineContext().job
    val writer = launch {
        val batch = ArrayList<T>(batchSize)
        for (item in channel) {
            batch += item
            if (batch.size >= batchSize) { consume(batch.toList()); batch.clear() }
        }
        if (batch.isNotEmpty()) consume(batch.toList())
    }
    writer.invokeOnCompletion { cause -> if (cause != null) channel.cancel(CancellationException("writer failed", cause)) }
    val result = try {
        produce { item ->
            callerJob.ensureActive()
            channel.trySendBlocking(item).getOrThrow()
        }
    } catch (t: Throwable) {
        channel.cancel(CancellationException("producer failed", t))
        throw t
    }
    channel.close()
    writer.join()
    result
}
