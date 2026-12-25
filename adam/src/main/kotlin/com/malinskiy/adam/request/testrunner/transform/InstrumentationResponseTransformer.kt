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

package com.malinskiy.adam.request.transform

import com.malinskiy.adam.Const
import com.malinskiy.adam.request.testrunner.TestAssumptionFailed
import com.malinskiy.adam.request.testrunner.TestEnded
import com.malinskiy.adam.request.testrunner.TestEvent
import com.malinskiy.adam.request.testrunner.TestFailed
import com.malinskiy.adam.request.testrunner.TestIdentifier
import com.malinskiy.adam.request.testrunner.TestIgnored
import com.malinskiy.adam.request.testrunner.TestRunEnded
import com.malinskiy.adam.request.testrunner.TestRunFailed
import com.malinskiy.adam.request.testrunner.TestRunFailing
import com.malinskiy.adam.request.testrunner.TestRunStartedEvent
import com.malinskiy.adam.request.testrunner.TestStarted
import com.malinskiy.adam.request.testrunner.model.Status
import com.malinskiy.adam.request.testrunner.model.TokenType

public class InstrumentationResponseTransformer : ProgressiveResponseTransformer<List<TestEvent>?> {
    public var buffer: StringBuffer = StringBuffer()

    private var startReported = false
    private var finishReported = false
    private var testsExpected = 0
    private var testsExecuted = 0
    private var testMetrics = linkedMapOf<String, String>()

    override suspend fun process(bytes: ByteArray, offset: Int, limit: Int): List<TestEvent>? {
        buffer.append(String(bytes, offset, limit, Const.DEFAULT_TRANSPORT_ENCODING))

        val result = mutableListOf<TestEvent>()
        while (true) {
            val atom = findAtom() ?: break
            parse(atom)?.let(result::addAll)
        }

        return result.ifEmpty { null }
    }

    private fun findAtom(): List<String>? {
        val tokenPosition = buffer.indexOfAny(
            listOf(
                TokenType.INSTRUMENTATION_STATUS_CODE.name,
                TokenType.INSTRUMENTATION_CODE.name,
            ),
        )

        if (tokenPosition == -1) {
            return null
        }

        val nextLineBreak = buffer.indexOfAny(charArrayOf('\n', '\r'), startIndex = tokenPosition)
        if (nextLineBreak == -1) {
            return null
        }

        val atom = buffer.substring(0, nextLineBreak).lines()
        buffer = buffer.delete(0, nextLineBreak + 1)
        return atom
    }

    override fun transform(): List<TestEvent>? {
        if (finishReported) return null

        finishReported = true
        return when {
            !startReported -> listOf(TestRunFailed("No test results\n$buffer".trim()))

            testsExpected > testsExecuted -> listOf(
                TestRunFailed("Test run failed to complete. Expected $testsExpected tests, executed $testsExecuted"),
            )

            else -> listOf(TestRunEnded(0, emptyMap()))
        }
    }

    private fun parse(atom: List<String>): List<TestEvent>? {
        val last = atom.last()
        return when {
            last.startsWith(TokenType.INSTRUMENTATION_STATUS_CODE.name) -> {
                parseStatusCode(last, atom.subList(0, atom.size - 1))
            }

            last.startsWith(TokenType.INSTRUMENTATION_CODE.name) -> parseInstrumentationCode(last, atom)

            else -> null
        }
    }

    /**
     * 1 - Test running
     * 0 - Test passed
     * -2 - assertion failure
     * -1 - other exceptions
     */
    private fun parseStatusCode(last: String, atom: List<String>): List<TestEvent>? {
        val status = Status.valueOf(last.substringAfter(':', "").trim().toIntOrNull())
        if (status == Status.UNKNOWN) return null
        val parameters: Map<String, String> = atom.toMap()

        val events = mutableListOf<TestEvent>()
        if (!startReported) {
            parameters["numtests"]?.toIntOrNull()?.let {
                events.add(TestRunStartedEvent(it))
                testsExpected = it
            }
            startReported = true
        }

        val className = parameters["class"]
        val testName = parameters["test"]
        val id = if (className != null && testName != null) TestIdentifier(className, testName) else null
        val stack = parameters["stack"]
        when (status) {
            Status.START -> if (id != null) events.add(TestStarted(id))

            Status.IN_PROGRESS -> testMetrics.putAll(parameters.filterKeys { it !in KNOWN_KEYS })

            Status.ERROR, Status.FAILURE -> {
                if (id != null) {
                    events.add(TestFailed(id, stack.orEmpty()))
                } else if (stack != null) {
                    events.add(TestRunFailing(parameters["stream"] ?: "Unexpected failure during execution", stack))
                }
            }

            Status.IGNORED -> if (id != null) events.add(TestIgnored(id))

            Status.ASSUMPTION_FAILURE -> if (id != null) events.add(TestAssumptionFailed(id, stack.orEmpty()))

            Status.SUCCESS, Status.UNKNOWN -> Unit
        }
        if (status.isTerminal()) {
            if (id != null) events.add(TestEnded(id, testMetrics))
            testMetrics = linkedMapOf()
            testsExecuted++
        }
        return events.ifEmpty { null }
    }

    /**
     * Session Result Code:
     * -1: Success
     * other: Failure
     */
    private fun parseInstrumentationCode(
        last: String,
        atom: List<String>,
    ): List<TestEvent>? {
        finishReported = true
        val code = last.substringAfter(':', "").trim().toIntOrNull()
        val time = atom.lastOrNull { it.startsWith("Time: ") }
            ?.removePrefix("Time: ")?.toDoubleOrNull()?.times(1000)?.toLong() ?: 0L
        val parameters = atom.dropLast(1).toMap("INSTRUMENTATION_RESULT:")
        if (code == -1) {
            return listOf(TestRunEnded(time, parameters.filterKeys { it !in KNOWN_KEYS }))
        }
        return listOf(
            TestRunFailed(parameters["shortMsg"] ?: "Unexpected INSTRUMENTATION_CODE: $code"),
            TestRunEnded(time, emptyMap()),
        )
    }

    public companion object {
        public val KNOWN_KEYS: Set<String> =
            setOf("test", "class", "stack", "numtests", "Error", "shortMsg", "stream", "current", "id")
    }
}

private fun List<String>.toMap(delimiter: String = "INSTRUMENTATION_STATUS: "): Map<String, String> {
    return this.filter { it.isNotEmpty() }.joinToString(separator = "\n").split(delimiter).mapNotNull {
        /**
         * Generally, the stacktrace field will have only a single = sign.
         * But as observed on Sony Xperia D5833, it can contain multiple `=` signs (because stacktrace value is equal to the stream)
         */
        val trimmed = it.trim()
        val delimiterIndex = trimmed.indexOf('=')

        if (delimiterIndex <= 0 || delimiterIndex + 1 >= trimmed.length) return@mapNotNull null

        Pair(trimmed.substring(0, delimiterIndex), trimmed.substring(delimiterIndex + 1, trimmed.length))
    }.toMap()
}
