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

package com.malinskiy.adam.server.stub

import com.malinskiy.adam.AndroidDebugBridgeClient
import com.malinskiy.adam.AndroidDebugBridgeClientFactory
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.toJavaAddress
import io.ktor.util.network.port
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import java.io.Closeable
import kotlin.coroutines.CoroutineContext
import java.net.InetSocketAddress as JavaInetSocketAddress

public class EmulatorConsoleServer : CoroutineScope, Closeable {
    private val handlers = ServerHandlers()
    private val selector = SelectorManager(Dispatchers.IO)
    override val coroutineContext: CoroutineContext get() = handlers.coroutineContext

    public var port: Int = 0

    public suspend fun startAndListen(
        block: suspend (ConsoleReadChannel, ConsoleWriteChannel) -> Unit,
    ): Pair<AndroidDebugBridgeClient, JavaInetSocketAddress> {
        val address = InetSocketAddress("127.0.0.1", port)
        val server = aSocket(selector).tcp().bind(address)
        port = server.localAddress.toJavaAddress().port

        val client = AndroidDebugBridgeClientFactory().build()
        handlers.serve {
            while (isActive) {
                server.serveConnection { input, output ->
                    block(ConsoleReadChannel(input), ConsoleWriteChannel(output))
                }
            }
        }.invokeOnCompletion {
            server.close()
            client.close()
        }

        return client to JavaInetSocketAddress(address.hostname, port)
    }

    override fun close(): Unit = runBlocking {
        try {
            handlers.stop()
        } finally {
            selector.close()
        }
    }
}
