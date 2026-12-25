/*
 * Copyright (C) 2019 Anton Malinskiy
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

import com.malinskiy.adam.request.ComplexRequest
import com.malinskiy.adam.request.NonSpecifiedTarget
import com.malinskiy.adam.request.Target
import com.malinskiy.adam.transport.Socket
import com.malinskiy.adam.transport.withMaxPacketBuffer
import java.io.ByteArrayOutputStream

/**
 * shell v2 service required for this request
 */
public abstract class SyncShellCommandRequest<T : Any?>(
    public val cmd: String,
    target: Target = NonSpecifiedTarget,
    socketIdleTimeout: Long? = null,
) :
    ComplexRequest<T>(target, socketIdleTimeout) {

    /**
     * Descendants should override this method to map the response to appropriate output
     */
    public abstract fun convertResult(response: ShellCommandResult): T

    override fun serialize(): ByteArray = createBaseRequest("shell,v2,raw:$cmd")
    override suspend fun readElement(socket: Socket): T {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val exitCode = withMaxPacketBuffer {
            val data = array()
            var exit: Int?
            do {
                exit = readShellPacket(socket, data, ignoreUnsupported = false) { type, count ->
                    val output = if (type == MessageType.STDOUT) stdout else stderr
                    output.write(data, 0, count)
                }
            } while (exit == null)
            exit
        }
        return convertResult(ShellCommandResult(stdout.toByteArray(), stderr.toByteArray(), exitCode))
    }
}
