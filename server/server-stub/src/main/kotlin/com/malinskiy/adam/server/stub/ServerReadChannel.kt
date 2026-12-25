/*
 * Copyright (C) 2020 Anton Malinskiy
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

package com.malinskiy.adam.server.stub

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.malinskiy.adam.Const
import com.malinskiy.adam.exception.UnsupportedSyncProtocolException
import com.malinskiy.adam.request.shell.v2.MessageType
import com.malinskiy.adam.request.sync.v2.CompressionType
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readFully
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import io.ktor.utils.io.readByte as channelReadByte
import io.ktor.utils.io.readInt as channelReadInt

public class ServerReadChannel(private val delegate: ByteReadChannel) : ByteReadChannel by delegate {

    public suspend fun readByte(): Byte = delegate.channelReadByte()

    public suspend fun readIntLittleEndian(): Int = Integer.reverseBytes(delegate.channelReadInt())

    public suspend fun readFully(dst: ByteArray, offset: Int, length: Int) {
        delegate.readFully(dst, offset, offset + length)
    }
    public suspend fun receiveCommand(): String {
        val length = String(receiveProtocolMessage(), Const.DEFAULT_TRANSPORT_ENCODING).toInt(16)
        return String(receiveBytes(length), Const.DEFAULT_TRANSPORT_ENCODING)
    }

    public suspend fun receiveBytes(length: Int): ByteArray {
        val bytes = ByteArray(length)
        readFully(bytes, 0, length)
        return bytes
    }

    public suspend fun receiveProtocolMessage(): ByteArray = receiveBytes(4)

    private suspend fun expectMessage(expected: String) {
        val message = String(receiveProtocolMessage(), Const.DEFAULT_TRANSPORT_ENCODING)
        if (message != expected) throw RuntimeException("Unexpected protocol message $message, expected $expected")
    }

    private suspend fun receiveString(): String =
        String(receiveBytes(readIntLittleEndian()), Const.DEFAULT_TRANSPORT_ENCODING)

    private suspend fun receivePath(command: String): String {
        expectMessage(command)
        return receiveString()
    }

    public suspend fun receiveStat(): String = receivePath("STAT")
    public suspend fun receiveStatV2(): String = receivePath("LST2")
    public suspend fun receiveList(): String = receivePath("LIST")
    public suspend fun receiveListV2(): String = receivePath("LIS2")
    public suspend fun receiveSend(): String = receivePath("SEND")
    public suspend fun receiveRecv(): String = receivePath("RECV")

    public suspend fun receiveSendV2(): Triple<String, Int, Int> {
        val path = receivePath("SND2")
        expectMessage("SND2")
        return Triple(path, readIntLittleEndian(), readIntLittleEndian())
    }

    public suspend fun receiveRecv2(): String {
        val path = receivePath("RCV2")
        expectMessage("RCV2")
        val flags = readIntLittleEndian()
        val compression = CompressionType.entries.find { it.toFlag() == flags }
        if (compression != CompressionType.NONE) throw RuntimeException("Unexpected compression type $compression")
        return path
    }

    public suspend fun receiveFile(file: File): File = withContext(Dispatchers.IO) {
        val dataBuffer = ByteArray(Const.MAX_FILE_PACKET_LENGTH)
        file.outputStream().buffered().use { output ->
            while (true) {
                val header = receiveProtocolMessage()
                val length = readIntLittleEndian()
                if (header.contentEquals(Const.Message.DONE)) break
                if (!header.contentEquals(Const.Message.DATA) || length !in 0..dataBuffer.size) {
                    throw UnsupportedSyncProtocolException()
                }
                readFully(dataBuffer, 0, length)
                output.write(dataBuffer, 0, length)
            }
        }
        file
    }

    public suspend fun receiveShellV2Stdin(): String {
        readByte().apply { assertThat(this).isEqualTo(MessageType.STDIN.toValue().toByte()) }
        return receiveString()
    }

    public suspend fun receiveShellV2StdinClose() {
        readByte().apply { assertThat(this).isEqualTo(MessageType.CLOSE_STDIN.toValue().toByte()) }
        assertThat(readIntLittleEndian()).isEqualTo(0)
    }
}
