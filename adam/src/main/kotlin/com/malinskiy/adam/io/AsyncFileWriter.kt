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

import com.malinskiy.adam.transport.AdamMaxFilePacketPool
import com.malinskiy.adam.transport.SuspendCloseable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext

public class AsyncFileWriter(
    private val file: File,
    override val coroutineContext: CoroutineContext = Dispatchers.IO,
) : CoroutineScope, SuspendCloseable {
    private val bufferChannel = Channel<ByteBuffer>(capacity = 2, onUndeliveredElement = AdamMaxFilePacketPool::recycle)
    private var job: Deferred<Unit>? = null

    @Suppress("BlockingMethodInNonBlockingContext")
    public fun start() {
        check(job == null) { "Writer already started" }
        val writer = async {
            file.parentFile?.mkdirs()
            file.outputStream().buffered().use { output ->
                for (buffer in bufferChannel) {
                    try {
                        output.write(buffer.array(), buffer.arrayOffset() + buffer.position(), buffer.remaining())
                    } finally {
                        AdamMaxFilePacketPool.recycle(buffer)
                    }
                }
            }
        }
        job = writer
        writer.invokeOnCompletion { error ->
            bufferChannel.close(error)
            bufferChannel.cancel()
        }
    }

    public suspend fun write(byteBuffer: ByteBuffer) {
        bufferChannel.send(byteBuffer)
    }

    override suspend fun close() {
        bufferChannel.close()
        job?.await()
    }
}
