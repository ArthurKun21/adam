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

package com.malinskiy.adam.request.emu

import com.malinskiy.adam.exception.RequestRejectedException
import com.malinskiy.adam.extension.copyTo
import com.malinskiy.adam.request.transform.StringResponseTransformer
import com.malinskiy.adam.transport.Socket
import com.malinskiy.adam.transport.withDefaultBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress

/**
 * This request is completely different to other requests: it connects directly to emulator instead of adb server
 * For simplicity it can be used in the same way as adb server requests and shares the socket creation logic (and hence the coroutine
 * context) with other requests
 *
 * @param cmd use `help` to list all available commands, may be emulator-dependant
 * @param address emulator console host and port, typically `localhost:5554` for `emulator-5554`
 * @param authToken authentication token is required for connecting to emulator. If null, will be read from $HOME/.emulator_console_auth_token.
 * If you want to remove the auth completely - $HOME/.emulator_console_auth_token file should be empty
 * @param cleanResponse by default all responses contain the emulator auth output that is unnecessary. If you want  the output to include
 * everything the emulator returns - set this to false
 */
public class EmulatorCommandRequest(
    private val cmd: String,
    public val address: InetSocketAddress,
    private val authToken: String? = null,
    private val cleanResponse: Boolean = true,
    public val idleTimeoutOverride: Long? = null,
) {
    private suspend fun readAuthToken(): String = withContext(Dispatchers.IO) {
        val file = File(System.getProperty("user.home"), ".emulator_console_auth_token")
        if (file.isFile) file.readText().trim() else ""
    }

    public suspend fun process(socket: Socket): String {
        val token = authToken ?: readAuthToken()
        val commands = buildString {
            if (token.isNotEmpty()) appendLine("auth $token")
            appendLine(cmd)
            appendLine("quit")
        }
        socket.writeFully(commands.toByteArray())
        val transformer = StringResponseTransformer()
        withDefaultBuffer { socket.copyTo(transformer, this) }
        val output = transformer.rawOutput()
        if (!cleanResponse) return output

        var start = 0
        repeat(if (token.isEmpty()) 1 else 2) {
            val delimiter = output.indexOf(OUTPUT_DELIMITER, start)
            if (delimiter < 0) throw RequestRejectedException("Missing emulator console acknowledgement")
            start = delimiter + OUTPUT_DELIMITER.length
        }
        return output.substring(start)
    }

    public companion object {
        /**
         * Note: the following messages are expected to be quite stable from emulator.
         * Emulator console will send the following message upon connection:
         *
         * Android Console: Authentication required
         * Android Console: type 'auth <auth_token>' to authenticate
         * Android Console: you can find your <auth_token> in
         * '/<path-to-home>/.emulator_console_auth_token'
         * OK\r\n
         *
         * and the following after authentication:
         * Android Console: type 'help' for a list of commands
         * OK\r\n
         *
         * So we try to search and skip first two "OK\r\n", return the rest.
         *
         */
        public const val OUTPUT_DELIMITER: String = "OK\r\n"
    }
}
