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

package com.malinskiy.adam.request.shell.v2

import com.malinskiy.adam.request.AsyncChannelRequest
import com.malinskiy.adam.request.NonSpecifiedTarget
import com.malinskiy.adam.request.Target
import com.malinskiy.adam.transport.Socket
import com.malinskiy.adam.transport.withMaxPacketBuffer
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel

public open class ChanneledShellCommandRequest(
    private val cmd: String,
    channel: ReceiveChannel<ShellCommandInputChunk>,
    target: Target = NonSpecifiedTarget,
    socketIdleTimeout: Long? = null,
) : AsyncChannelRequest<ShellCommandResultChunk, ShellCommandInputChunk>(
    target = target,
    channel = channel,
    socketIdleTimeout = socketIdleTimeout,
) {

    override suspend fun readElement(socket: Socket, sendChannel: SendChannel<ShellCommandResultChunk>): Boolean {
        withMaxPacketBuffer {
            val data = array()
            val exit = readShellPacket(socket, data, ignoreUnsupported = true) { type, count ->
                val chunk = if (type == MessageType.STDOUT) {
                    ShellCommandResultChunk(stdout = data.copyOf(count))
                } else {
                    ShellCommandResultChunk(stderr = data.copyOf(count))
                }
                sendChannel.send(chunk)
            } ?: return false
            sendChannel.send(ShellCommandResultChunk(exitCode = exit))
            return true
        }
    }

    /**
     * Handles stdin
     */
    override suspend fun writeElement(element: ShellCommandInputChunk, socket: Socket) {
        element.stdin?.let { bytes ->
            socket.writeByte(MessageType.STDIN.toValue())
            socket.writeIntLittleEndian(bytes.size)
            socket.writeFully(bytes)
        }

        if (element.close) {
            socket.writeByte(MessageType.CLOSE_STDIN.toValue())
            socket.writeIntLittleEndian(0)
        }
    }

    override fun serialize(): ByteArray = createBaseRequest("shell,v2,raw:$cmd")
}

public data class ShellCommandResultChunk(
    public val stdout: ByteArray? = null,
    public val stderr: ByteArray? = null,
    public val exitCode: Int? = null,
) {
    override fun equals(other: Any?): Boolean = other is ShellCommandResultChunk &&
        exitCode == other.exitCode && stdout.contentEquals(other.stdout) && stderr.contentEquals(other.stderr)

    override fun hashCode(): Int {
        var result = stdout?.contentHashCode() ?: 0
        result = 31 * result + (stderr?.contentHashCode() ?: 0)
        result = 31 * result + (exitCode ?: 0)
        return result
    }
}

public data class ShellCommandInputChunk(
    public val stdin: ByteArray? = null,
    public val close: Boolean = false,
) {
    override fun equals(other: Any?): Boolean =
        other is ShellCommandInputChunk && close == other.close && stdin.contentEquals(other.stdin)

    override fun hashCode(): Int {
        var result = stdin?.contentHashCode() ?: 0
        result = 31 * result + close.hashCode()
        return result
    }
}
