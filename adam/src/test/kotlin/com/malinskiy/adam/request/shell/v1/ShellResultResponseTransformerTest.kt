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

package com.malinskiy.adam.request.shell.v1

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.malinskiy.adam.exception.RequestRejectedException
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ShellResultResponseTransformerTest {
    @Test
    fun testPreservesBinaryStdoutWithinSlice() = runBlocking {
        val transformer = ShellResultResponseTransformer()
        transformer.process(byteArrayOf(10, -1, 120, 49, 10), 1, 3)
        val result = transformer.transform()
        assertThat(result.stdout).isEqualTo(byteArrayOf(-1))
        assertThat(result.exitCode).isEqualTo(1)
    }

    @Test(expected = RequestRejectedException::class)
    fun testNoExitCodeDelimiter() {
        runBlocking {
            ShellResultResponseTransformer().apply {
                val bytes = "nothing".toByteArray()
                process(bytes, 0, bytes.size)
            }.transform()
        }
    }

    @Test(expected = RequestRejectedException::class)
    fun testInvalidExitCode() {
        runBlocking {
            ShellResultResponseTransformer().apply {
                val bytes = "nothingxtest".toByteArray()
                process(bytes, 0, bytes.size)
            }.transform()
        }
    }
}
