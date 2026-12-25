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

package com.malinskiy.adam.request.testrunner.transform

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.arthurkun21.adam.instrumentation.ResultsBundle
import com.arthurkun21.adam.instrumentation.ResultsBundleEntry
import com.arthurkun21.adam.instrumentation.Session
import com.arthurkun21.adam.instrumentation.TestStatus
import com.malinskiy.adam.request.testrunner.TestEnded
import com.malinskiy.adam.request.testrunner.TestEvent
import com.malinskiy.adam.request.transform.ProtoInstrumentationResponseTransformer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.Test

class ProtoInstrumentationResponseTransformerTest {
    @Test
    fun testFragmentedSuccessEmitsOneEnd() = runBlocking {
        val results = ResultsBundle(
            listOf(
                ResultsBundleEntry("numtests", valueInt = 1),
                ResultsBundleEntry("class", "Demo"),
                ResultsBundleEntry("test", "works"),
            ),
        )
        val status = TestStatus(resultCode = 0, results = results)
        val bytes = ProtoBuf.encodeToByteArray(Session(listOf(status.copy(resultCode = 1), status, status)))
        val transformer = ProtoInstrumentationResponseTransformer()
        val events = bytes.indices.flatMap { transformer.process(bytes, it, 1).orEmpty() }
        assertThat(events.filterIsInstance<TestEnded>().map { it.id.testName }).isEqualTo(listOf("works"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun testPacketLimitAppliesAcrossFragments() = runBlocking {
        val transformer = ProtoInstrumentationResponseTransformer(2)
        transformer.process(byteArrayOf(10, 3), 0, 2)
        transformer.process(byteArrayOf(1), 0, 1)
        Unit
    }

    @Test
    fun testSingleFailure() {
        runBlocking {
            val transformer = ProtoInstrumentationResponseTransformer()

            val protoBytes = javaClass.getResourceAsStream("/instrumentation/proto_1.input").readBytes()

            val events = mutableListOf<TestEvent>()

            transformer.process(protoBytes, 0, 175)?.let { events.addAll(it) }
            transformer.process(protoBytes, 175, 11776)?.let { events.addAll(it) }
            transformer.process(protoBytes, 175 + 11776, 8347)?.let { events.addAll(it) }
            transformer.process(protoBytes, 175 + 11776 + 8347, 2466)?.let { events.addAll(it) }
            transformer.transform()?.let { events.addAll(it) }

            assertThat(events.joinToString("\n"))
                .isEqualTo(javaClass.getResourceAsStream("/instrumentation/proto_log_1.expected").reader().readText())
        }
    }
}
