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

package com.malinskiy.adam.request.sync.base

import com.malinskiy.adam.Const
import com.malinskiy.adam.exception.PullFailedException
import com.malinskiy.adam.exception.UnsupportedSyncProtocolException
import com.malinskiy.adam.extension.compatFlip
import com.malinskiy.adam.extension.compatLimit
import com.malinskiy.adam.io.AsyncFileWriter
import com.malinskiy.adam.request.AsyncChannelRequest
import com.malinskiy.adam.request.ValidationResponse
import com.malinskiy.adam.request.sync.v1.StatFileRequest
import com.malinskiy.adam.request.sync.validateRemotePath
import com.malinskiy.adam.transport.AdamMaxFilePacketPool
import com.malinskiy.adam.transport.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.SendChannel
import java.io.File
import kotlin.coroutines.CoroutineContext

public abstract class BasePullFileRequest(
    private val remotePath: String,
    local: File,
    private val size: Long? = null,
    coroutineContext: CoroutineContext = Dispatchers.IO,
) : AsyncChannelRequest<Double, Unit>() {
    private val header = ByteArray(4)

    // A FAIL before the first DATA or DONE must leave an existing destination untouched.
    private val writer = lazy { AsyncFileWriter(local, coroutineContext).apply { start() } }
    public var totalBytes: Long = -1L
    public var currentPosition: Long = 0L

    override suspend fun handshake(socket: Socket) {
        super.handshake(socket)
        totalBytes = size ?: StatFileRequest(remotePath).readElement(socket).size.toLong()
    }

    override suspend fun readElement(socket: Socket, sendChannel: SendChannel<Double>): Boolean {
        socket.readFully(header, 0, header.size)
        val length = socket.readIntLittleEndian()
        if (header.contentEquals(Const.Message.DONE)) {
            writer.value.close()
            if (totalBytes == 0L) sendChannel.send(1.0)
            return true
        }
        if (length !in 0..Const.MAX_FILE_PACKET_LENGTH) throw UnsupportedSyncProtocolException()
        if (header.contentEquals(Const.Message.FAIL)) {
            val message = ByteArray(length)
            socket.readFully(message, 0, length)
            throw PullFailedException("Failed to pull file $remotePath: ${message.decodeToString()}")
        }
        if (!header.contentEquals(Const.Message.DATA)) {
            throw UnsupportedSyncProtocolException("Unexpected header message ${header.decodeToString()}")
        }

        val buffer = AdamMaxFilePacketPool.borrow()
        try {
            socket.readFully(buffer.compatLimit(length))
        } catch (error: Throwable) {
            AdamMaxFilePacketPool.recycle(buffer)
            throw error
        }
        writer.value.write(buffer.compatFlip())
        currentPosition += length
        if (totalBytes > 0) sendChannel.send(currentPosition.toDouble() / totalBytes)
        return false
    }

    override suspend fun close(channel: SendChannel<Double>) {
        if (writer.isInitialized()) writer.value.close()
    }

    override fun serialize(): ByteArray = createBaseRequest("sync:")

    override fun validate(): ValidationResponse = validateRemotePath(remotePath)

    override suspend fun writeElement(element: Unit, socket: Socket): Unit = Unit
}
