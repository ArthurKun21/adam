package com.malinskiy.adam.transport

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.malinskiy.adam.extension.copyTo
import com.malinskiy.adam.extension.readProtocolString
import com.malinskiy.adam.request.transform.StringResponseTransformer
import com.malinskiy.adam.server.stub.StubSocket
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.nio.ByteBuffer

class TransportTest {
    @Test
    fun testCopyRespectsLimitAndReassemblesSplitUtf8() = runBlocking {
        val socket = StubSocket("文b!".toByteArray())
        val transformer = StringResponseTransformer()
        transformer.process("skip:a".toByteArray(), 5, 1)
        assertThat(socket.copyTo(transformer, ByteBuffer.allocateDirect(2), 4)).isEqualTo(4L)
        assertThat(transformer.transform()).isEqualTo("a文b")
        assertThat(socket.readByte()).isEqualTo('!'.code.toByte())
    }

    @Test
    fun testLargeProtocolStringLeavesNextFrameIntact() = runBlocking {
        val payload = "é".repeat(0x4000)
        val socket = StubSocket("8000${payload}0001x".toByteArray())
        assertThat(socket.readProtocolString()).isEqualTo(payload)
        assertThat(socket.readProtocolString()).isEqualTo("x")
    }

    @Test
    fun testCloseFailureIsSuppressedOnOriginalError() = runBlocking {
        val original = IllegalArgumentException()
        val cleanup = IllegalStateException()
        var attempts = 0
        val resource = object : SuspendCloseable {
            override suspend fun close() {
                attempts++
                throw cleanup
            }
        }
        val error = runCatching { resource.use { throw original } }.exceptionOrNull()
        assertThat(error).isEqualTo(original)
        assertThat(original.suppressed.toList()).isEqualTo(listOf(cleanup))
        assertThat(attempts).isEqualTo(1)
    }
}
