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
import com.malinskiy.adam.server.stub.dsl.Expectation
import com.malinskiy.adam.server.stub.dsl.Session
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.network.sockets.toJavaAddress
import io.ktor.util.network.port
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

internal class ServerHandlers : CoroutineScope {
    private val job = SupervisorJob()
    private val failure = AtomicReference<Throwable?>()
    override val coroutineContext: CoroutineContext = Dispatchers.IO.limitedParallelism(4) + job

    fun serve(block: suspend CoroutineScope.() -> Unit) = launch {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // Report handler failures on the test thread, including assertions during shutdown.
            if (isActive || error is AssertionError) failure.compareAndSet(null, error)
        }
    }

    suspend fun stop() {
        job.cancelAndJoin()
        failure.getAndSet(null)?.let { throw it }
    }
}

public class AndroidDebugBridgeServer : CoroutineScope {
    private val handlers = ServerHandlers()
    override val coroutineContext: CoroutineContext get() = handlers.coroutineContext

    public val client: AndroidDebugBridgeClient by lazy {
        AndroidDebugBridgeClientFactory().apply {
            port = this@AndroidDebugBridgeServer.port
        }.build()
    }

    public var port: Int = 0

    public lateinit var server: ServerSocket
    public lateinit var selector: SelectorManager

    public fun start(): AndroidDebugBridgeClient {
        val address = InetSocketAddress("127.0.0.1", port)
        selector = SelectorManager(Dispatchers.IO)
        server = try {
            runBlocking { aSocket(selector).tcp().bind(address) }
        } catch (error: Throwable) {
            selector.close()
            throw error
        }
        port = server.localAddress.toJavaAddress().port

        return client
    }

    public fun session(block: suspend Session.() -> Unit) {
        listen { input, output -> Session(input, output).block() }
    }

    public fun multipleSessions(block: suspend Expectation.() -> Unit) {
        handlers.serve {
            val expectation = Expectation().apply { block() }
            while (isActive) {
                server.serveConnection { input, output ->
                    val session = Session(ServerReadChannel(input), ServerWriteChannel(output))
                    check(expectation.select(session)) { "No handler registered for request" }
                }
            }
        }
    }

    public fun listen(block: suspend (input: ServerReadChannel, output: ServerWriteChannel) -> Unit) {
        handlers.serve {
            server.serveConnection { input, output -> block(ServerReadChannel(input), ServerWriteChannel(output)) }
        }
    }

    public suspend fun dispose() {
        try {
            handlers.stop()
        } finally {
            if (::server.isInitialized) {
                server.close()
                client.close()
            }
            if (::selector.isInitialized) selector.close()
        }
    }
}

internal suspend fun ServerSocket.serveConnection(block: suspend (ByteReadChannel, ByteWriteChannel) -> Unit) {
    val socket = accept()
    try {
        val input = socket.openReadChannel()
        val output = socket.openWriteChannel(autoFlush = true)
        try {
            block(input, output)
        } finally {
            output.flushAndClose()
        }
    } finally {
        socket.close()
    }
}
