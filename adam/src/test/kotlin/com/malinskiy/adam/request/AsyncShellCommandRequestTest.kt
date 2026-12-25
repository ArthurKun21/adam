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

package com.malinskiy.adam.request

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.malinskiy.adam.Const
import com.malinskiy.adam.exception.RequestValidationException
import com.malinskiy.adam.request.shell.AsyncCompatShellCommandRequest
import com.malinskiy.adam.request.shell.v1.ChanneledShellCommandRequest
import com.malinskiy.adam.request.shell.v2.ShellCommandResultChunk
import com.malinskiy.adam.server.junit4.AdbServerRule
import io.ktor.utils.io.discard
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test

class AsyncShellCommandRequestTest {
    @get:Rule val adb = AdbServerRule()

    @Test
    fun testCancellingConvertedOutputStopsSocketReader() = runBlocking {
        adb.session {
            expectShell { "watch" }.accept().respond("ready")
            input.discard()
        }
        // The timeout also covers waiting for child coroutines to finish.
        withTimeout(5_000) {
            val request = object : AsyncCompatShellCommandRequest<String>("watch", emptyList(), coroutineScope = this) {
                override suspend fun convertChunk(response: ShellCommandResultChunk) = response.stdout?.decodeToString()
                override suspend fun close(channel: SendChannel<String>) = Unit
            }
            val output = adb.client.execute(request)
            assertThat(output.receive()).isEqualTo("ready")
            output.cancel()
        }
    }

    @Test
    fun testLengthCountsUtf8Bytes() {
        assertThat(ChanneledShellCommandRequest("文").serialize().decodeToString()).isEqualTo("0009shell:文")
    }

    @Test(expected = RequestValidationException::class)
    fun testOversizedCommandIsRejected() {
        ChanneledShellCommandRequest("é".repeat(32768)).serialize()
    }

    @Test
    fun testSimpleCommand() {
        assertThat(String(ChanneledShellCommandRequest("test").serialize(), Const.DEFAULT_TRANSPORT_ENCODING))
            .isEqualTo("000Ashell:test")
    }
}
