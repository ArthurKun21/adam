/*
 * Copyright (C) 2021 Anton Malinskiy
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.malinskiy.adam.io

import com.malinskiy.adam.Const
import com.malinskiy.adam.extension.compatLimit
import com.malinskiy.adam.request.transform.ResponseTransformer
import com.malinskiy.adam.transport.AdamMaxFilePacketPool
import com.malinskiy.adam.transport.Socket
import com.malinskiy.adam.transport.SuspendCloseable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext

/**
 * Reads file using passed coroutineContext and pushes updates of predefined structure using channel
 */
public class AsyncFileReader(
    private val file: File,
    private val start: Long = 0,
    private val offset: Int = 0,
    private val length: Int = Const.MAX_FILE_PACKET_LENGTH,
    override val coroutineContext: CoroutineContext = Dispatchers.IO,
) : CoroutineScope, SuspendCloseable {
    private val bufferChannel = Channel<ByteBuffer>(capacity = 2, onUndeliveredElement = AdamMaxFilePacketPool::recycle)
    private var job: Job? = null

    @Suppress("BlockingMethodInNonBlockingContext")
    public fun start() {
        check(job == null) { "Reader already started" }
        require(start >= 0 && length > 0 && offset in 0..Const.MAX_FILE_PACKET_LENGTH - length)
        val producer = async {
            file.inputStream().use { input ->
                input.channel.position(start)
                while (isActive) {
                    val buffer = AdamMaxFilePacketPool.borrow()
                    val count = try {
                        input.read(buffer.array(), offset, length)
                    } catch (error: Throwable) {
                        AdamMaxFilePacketPool.recycle(buffer)
                        throw error
                    }
                    if (count < 0) {
                        AdamMaxFilePacketPool.recycle(buffer)
                        break
                    }
                    bufferChannel.send(buffer.compatLimit(offset + count))
                }
            }
        }
        job = producer
        producer.invokeOnCompletion { bufferChannel.close(it) }
    }

    public suspend fun <T> read(block: suspend (ByteBuffer?) -> T): T {
        val result = bufferChannel.receiveCatching()
        result.exceptionOrNull()?.let { throw it }
        return block(result.getOrNull())
    }

    override suspend fun close() {
        bufferChannel.cancel()
        job?.cancelAndJoin()
    }
}

public suspend fun AsyncFileReader.copyTo(socket: Socket) {
    consumeBuffers { socket.writeFully(it) }
}

public suspend fun <T> AsyncFileReader.copyTo(transformer: ResponseTransformer<T>) {
    consumeBuffers { transformer.process(it.array(), it.position(), it.remaining()) }
}

private suspend inline fun AsyncFileReader.consumeBuffers(consume: (ByteBuffer) -> Unit) {
    while (true) {
        val buffer = read { it } ?: return
        try {
            consume(buffer)
        } finally {
            AdamMaxFilePacketPool.recycle(buffer)
        }
    }
}
