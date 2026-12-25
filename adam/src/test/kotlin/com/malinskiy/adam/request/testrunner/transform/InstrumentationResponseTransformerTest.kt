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
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import com.malinskiy.adam.request.testrunner.TestEvent
import com.malinskiy.adam.request.testrunner.TestIdentifier
import com.malinskiy.adam.request.testrunner.TestRunFailed
import com.malinskiy.adam.request.testrunner.TestStarted
import com.malinskiy.adam.request.transform.InstrumentationResponseTransformer
import kotlinx.coroutines.runBlocking
import org.junit.Test

class InstrumentationResponseTransformerTest {
    @Test fun testSingleFailure() = checkLog(3, ::lines)

    @Test fun testComplex1() = checkLog(2, ::lines)

    @Test fun testComplex2() = checkLog(1, ::lines)

    @Test fun testIncompleteTests() = checkLog(4, ::lines)

    @Test fun testIncompleteTests2() = checkLog(5, ::lines)

    @Test fun testOtherFailure() = checkLog(6, ::lines)

    @Test fun testSingleBlock() = checkLog(7)

    @Test fun testFailureHandling() = checkLog(8)

    @Test fun testMetrics() = checkLog(9)

    @Test fun testRunMetrics() = checkLog(10)

    @Test fun testSingleTestMetric() = checkLog(11)

    @Test fun testSingleIgnoredTest() = checkLog(12)

    @Test fun missingListenerTest() = checkLog(13)

    @Test
    fun testNoResultsReported() {
        assertThat(InstrumentationResponseTransformer().transform().orEmpty()).containsExactly(
            TestRunFailed("No test results"),
        )
    }

    @Test
    fun testBufferFraming() = checkLog(6) { text ->
        lines(text).flatMap {
            val split = 7 * (it.length - 1) / 8
            listOf(it.take(split), it.drop(split))
        }
    }

    @Test
    fun testWindowsLineEnding() = checkLog(3) { text ->
        lines(text).map { it.replace("\n", "\r\n") }
    }

    @Test
    fun testUnknownAndMalformedFieldsDoNotLoseTheNextTest() = runBlocking {
        val bytes = """
            INSTRUMENTATION_STATUS_CODE: 777
            INSTRUMENTATION_STATUS: numtests=?
            INSTRUMENTATION_STATUS: malformed
            INSTRUMENTATION_STATUS: class=Demo
            INSTRUMENTATION_STATUS: test=works
            INSTRUMENTATION_STATUS_CODE: 1

        """.trimIndent().toByteArray()
        val events = InstrumentationResponseTransformer().process(bytes, 0, bytes.size)
        assertThat(events.orEmpty()).containsExactly(TestStarted(TestIdentifier("Demo", "works")))
    }

    private fun lines(text: String): List<String> = text.reader().readLines().map { "$it\n" }

    private fun checkLog(number: Int, chunks: (String) -> List<String> = { listOf(it) }) = runBlocking {
        val transformer = InstrumentationResponseTransformer()
        val path = "/instrumentation/log_$number"
        val events = mutableListOf<TestEvent>()
        for (chunk in chunks(javaClass.getResource("$path.input").readText())) {
            val bytes = chunk.toByteArray()
            events.addAll(transformer.process(bytes, 0, bytes.size).orEmpty())
        }
        events.addAll(transformer.transform().orEmpty())
        assertThat(events.joinToString("\n")).isEqualTo(javaClass.getResource("$path.expected").readText().trimEnd())
    }
}
