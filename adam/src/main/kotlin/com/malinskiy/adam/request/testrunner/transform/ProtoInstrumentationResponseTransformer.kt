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

import com.arthurkun21.adam.instrumentation.ResultsBundleEntry
import com.arthurkun21.adam.instrumentation.Session
import com.arthurkun21.adam.instrumentation.SessionStatusCode
import com.malinskiy.adam.Const
import com.malinskiy.adam.request.testrunner.TestAssumptionFailed
import com.malinskiy.adam.request.testrunner.TestEnded
import com.malinskiy.adam.request.testrunner.TestEvent
import com.malinskiy.adam.request.testrunner.TestFailed
import com.malinskiy.adam.request.testrunner.TestIdentifier
import com.malinskiy.adam.request.testrunner.TestIgnored
import com.malinskiy.adam.request.testrunner.TestRunEnded
import com.malinskiy.adam.request.testrunner.TestRunFailed
import com.malinskiy.adam.request.testrunner.TestRunStartedEvent
import com.malinskiy.adam.request.testrunner.TestStarted
import com.malinskiy.adam.request.testrunner.model.Finished
import com.malinskiy.adam.request.testrunner.model.NotStarted
import com.malinskiy.adam.request.testrunner.model.Running
import com.malinskiy.adam.request.testrunner.model.SessionResultCode
import com.malinskiy.adam.request.testrunner.model.State
import com.malinskiy.adam.request.testrunner.model.Status
import com.malinskiy.adam.request.testrunner.model.StatusKey
import com.malinskiy.adam.request.testrunner.model.TestStatusAggregator
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import java.io.ByteArrayOutputStream

/**
 * WARNING: the logcat field in the proto message can lead to huge memory consumption on devices as well as on the user's side.
 *
 * The logcat is read only once on the am instrument's side and the StringBuilder is uncapped. So if you have a huge logcat -
 * you'll have to transfer it via the socket and then also parse from protobuf and allocate a String in the JVM.
 *
 * The read loop catches exception and doesn't have a way to suspend until it can read the message properly.
 *
 * This needs work on the am instrument's side:
 * - proper framing support with length of the message sent first, then the actual message
 * - streaming logcat support: this should NOT be a one-shot operation, instead we can append to file while the test executes
 * - logcat command customisation: there is no way to change the format or filter at the moment, the command is hard-coded
 *
 * see frameworks/base/cmds/am/src/com/android/commands/am/Instrument.java#readLogcat
 */
public class ProtoInstrumentationResponseTransformer(
    private val maxProtobufPacketLength: Long = Const.MAX_PROTOBUF_PACKET_LENGTH,
) :
    ProgressiveResponseTransformer<List<TestEvent>?> {
    private val buffer = ByteArrayOutputStream()

    private var state: State = NotStarted
    private val testStatuses = linkedMapOf<TestIdentifier, TestStatusAggregator>()

    private val timeRegex = "Time: \\s*([\\d\\,]*[\\d\\.]+)".toRegex()

    override suspend fun process(bytes: ByteArray, offset: Int, limit: Int): List<TestEvent>? {
        if (state.terminal) return null

        require(buffer.size().toLong() + limit <= maxProtobufPacketLength) {
            "Instrumentation packet exceeds $maxProtobufPacketLength bytes"
        }
        buffer.write(bytes, offset, limit)

        try {
            val session = ProtoBuf.decodeFromByteArray<Session>(buffer.toByteArray())
            buffer.reset()
            val events = mutableListOf<TestEvent>()
            for (status in session.testStatus) {
                if (state == NotStarted) {
                    val testCount = status.results?.entries?.firstNotNullOfOrNull {
                        if (it.key == StatusKey.NUMTESTS.value) it.valueInt else null
                    } ?: continue

                    state = Running
                    events.add(TestRunStartedEvent(testCount))
                }

                var testClassName = ""
                var testMethodName = ""
                var stackTrace = ""
                val testMetrics = mutableMapOf<String, String>()
                status.results?.entries?.forEach { entry ->
                    if (entry.key != null) {
                        when (StatusKey.of(entry.key)) {
                            StatusKey.TEST -> testMethodName = entry.valueString ?: testMethodName

                            StatusKey.CLASS -> testClassName = entry.valueString ?: testClassName

                            StatusKey.STACK -> stackTrace = entry.valueString ?: stackTrace

                            StatusKey.CURRENT -> Unit

                            // Test index
                            StatusKey.NUMTESTS,
                            StatusKey.ERROR,
                            StatusKey.SHORTMSG,
                            StatusKey.STREAM,
                            StatusKey.ID,
                            -> Unit

                            StatusKey.UNKNOWN -> testMetrics[entry.key] = entry.valueToString()
                        }
                    }
                }

                var resultCodeOverride: Status? = null
                if (testClassName.isEmpty() && testMethodName.isEmpty()) {
                    testStatuses.entries.lastOrNull()?.let { previousTestStatus ->
                        testClassName = previousTestStatus.key.className
                        testMethodName = previousTestStatus.key.testName
                        resultCodeOverride = previousTestStatus.value.statusCode
                    }
                }

                if (testClassName.isNotBlank() && testMethodName.isNotBlank()) {
                    events.addAll(
                        updateTestState(
                            testClassName,
                            testMethodName,
                            resultCodeOverride ?: Status.valueOf(status.resultCode),
                            status.logcat,
                            stackTrace,
                            testMetrics,
                        ),
                    )
                }
            }

            session.sessionStatus?.let { sessionStatus ->
                state = Finished

                val testRunMetrics = mutableMapOf<String, String>()
                when (sessionStatus.statusCode) {
                    SessionStatusCode.SESSION_FINISHED -> {
                        if ((sessionStatus.resultCode) == SessionResultCode.ERROR.value) {
                            val errorMessage = sessionStatus.results?.entries
                                ?.firstOrNull { it.key == StatusKey.SHORTMSG.value }?.valueString.orEmpty()
                            events.add(TestRunFailed(errorMessage))
                        }

                        sessionStatus.results?.entries?.forEach { entry ->
                            if (entry.key != null && StatusKey.of(entry.key) == StatusKey.UNKNOWN) {
                                testRunMetrics[entry.key] = entry.valueToString()
                            }
                        }
                    }

                    SessionStatusCode.SESSION_ABORTED -> {
                        val errorText = sessionStatus.errorText ?: ""
                        val lastTest = testStatuses.entries.lastOrNull()

                        if (lastTest != null && !lastTest.value.statusCode.isTerminal()) {
                            events.add(TestFailed(lastTest.key, ""))

                            lastTest.value.metrics[Const.TEST_LOGCAT_METRIC] = lastTest.value.logcatBuilder.toString()
                            events.add(TestEnded(lastTest.key, lastTest.value.metrics))
                        }

                        events.add(TestRunFailed(errorText))
                    }

                    else -> Unit
                }

                val sessionOutput = sessionStatus.results?.entries
                    ?.firstOrNull { it.key == StatusKey.STREAM.value }?.valueToString()

                if (sessionOutput != null) {
                    val matchResult = timeRegex.find(sessionOutput)
                    val elapsedTime =
                        matchResult?.groups?.get(1)?.let { it.value.toFloatOrNull() }?.let { (it * 1000).toLong() }
                            ?: 0L
                    events.add(TestRunEnded(elapsedTime, testRunMetrics))
                }
            }

            return events
        } catch (e: SerializationException) {
            // wait for more input
            return null
        }
    }

    override fun transform(): List<TestEvent>? {
        buffer.reset()
        testStatuses.clear()
        return null
    }

    private fun updateTestState(
        className: String,
        methodName: String,
        resultCode: Status,
        logcat: String?,
        stackTrace: String,
        testMetrics: Map<String, String>,
    ): List<TestEvent> {
        val id = TestIdentifier(className, methodName)
        val events = mutableListOf<TestEvent>()
        val statusAggregator = testStatuses.computeIfAbsent(id) {
            events.add(TestStarted(id))
            return@computeIfAbsent TestStatusAggregator(Status.START)
        }

        logcat?.let { statusAggregator.logcatBuilder.append(it) }
        statusAggregator.metrics.putAll(testMetrics)

        if (statusAggregator.statusCode == resultCode) {
            return events
        }
        statusAggregator.statusCode = resultCode

        when (resultCode) {
            Status.ERROR, Status.FAILURE -> {
                events.add(TestFailed(id, stackTrace))
            }

            Status.IGNORED -> {
                events.add(TestIgnored(id))
                statusAggregator.logcatBuilder.clear()
            }

            Status.ASSUMPTION_FAILURE -> {
                events.add(TestAssumptionFailed(id, stackTrace))
            }

            Status.SUCCESS, Status.START, Status.IN_PROGRESS, Status.UNKNOWN -> Unit
        }

        if (resultCode.isTerminal()) {
            statusAggregator.metrics[Const.TEST_LOGCAT_METRIC] = statusAggregator.logcatBuilder.toString()
            events.add(TestEnded(id, statusAggregator.metrics))
        }

        return events
    }
}

private fun ResultsBundleEntry.valueToString(): String {
    return when {
        valueString != null -> valueString
        valueInt != null -> valueInt.toString()
        valueLong != null -> valueLong.toString()
        valueFloat != null -> valueFloat.toString()
        valueDouble != null -> valueDouble.toString()
        valueBytes != null -> valueBytes.decodeToString()
        valueBundle != null -> valueBundle.toString()
        else -> ""
    }
}
