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
import com.malinskiy.adam.exception.PushFailedException
import com.malinskiy.adam.extension.compatLimit
import com.malinskiy.adam.extension.readTransportResponse
import com.malinskiy.adam.io.AsyncFileReader
import com.malinskiy.adam.request.AsyncChannelRequest
import com.malinskiy.adam.request.ValidationResponse
import com.malinskiy.adam.request.sync.validateRemotePath
import com.malinskiy.adam.transport.AdamMaxFilePacketPool
import com.malinskiy.adam.transport.Socket
import com.malinskiy.adam.transport.withDefaultBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.SendChannel
import java.io.File
import java.nio.ByteOrder
import kotlin.coroutines.CoroutineContext

public abstract class BasePushFileRequest(
    private val local: File,
    protected val remotePath: String,
    protected val mode: String = "0777",
    coroutineContext: CoroutineContext = Dispatchers.IO,
) : AsyncChannelRequest<Double, Unit>() {
    protected val fileReader: AsyncFileReader = AsyncFileReader(
        file = local,
        start = 0,
        offset = 8,
        length = Const.MAX_FILE_PACKET_LENGTH - 8,
        coroutineContext = coroutineContext,
    )
    protected var totalBytes: Long = local.length()
    protected var currentPosition: Long = 0L
    protected val modeValue: Int
        get() = mode.toInt(8) and "0777".toInt(8)

    override suspend fun handshake(socket: Socket) {
        super.handshake(socket)
        fileReader.start()
    }

    override suspend fun readElement(socket: Socket, sendChannel: SendChannel<Double>): Boolean {
        val buffer = fileReader.read { it }
        if (buffer == null) {
            withDefaultBuffer {
                Const.Message.DONE.copyInto(array())
                order(ByteOrder.LITTLE_ENDIAN).putInt(4, (local.lastModified() / 1000).toInt())
                socket.writeFully(compatLimit(8))
            }
            val response = socket.readTransportResponse()
            if (!response.okay) {
                throw PushFailedException("adb didn't acknowledge the file transfer: ${response.message.orEmpty()}")
            }
            sendChannel.send(1.0)
            return true
        }

        try {
            val available = buffer.limit() - 8
            Const.Message.DATA.copyInto(buffer.array())
            buffer.order(ByteOrder.LITTLE_ENDIAN).putInt(4, available)
            socket.writeFully(buffer.array(), 0, buffer.limit())
            currentPosition += available
        } finally {
            AdamMaxFilePacketPool.recycle(buffer)
        }
        if (totalBytes > 0) sendChannel.send(currentPosition.toDouble() / totalBytes)
        return false
    }

    override fun serialize(): ByteArray = createBaseRequest("sync:")

    override suspend fun close(channel: SendChannel<Double>) {
        fileReader.close()
    }

    override suspend fun writeElement(element: Unit, socket: Socket): Unit = Unit

    override fun validate(): ValidationResponse {
        return if (!local.exists()) {
            ValidationResponse(false, "Local file $local doesn't exist")
        } else if (!local.isFile) {
            ValidationResponse(false, "$local is not a file")
        } else {
            validateRemotePath(remotePath)
        }
    }
}
