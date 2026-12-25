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

package com.malinskiy.adam.extension

import com.malinskiy.adam.Const
import com.malinskiy.adam.exception.RequestRejectedException
import com.malinskiy.adam.io.AsyncFileReader
import com.malinskiy.adam.io.copyTo
import com.malinskiy.adam.request.transform.ResponseTransformer
import com.malinskiy.adam.request.transform.StringResponseTransformer
import com.malinskiy.adam.transport.Socket
import com.malinskiy.adam.transport.TransportResponse
import com.malinskiy.adam.transport.use
import com.malinskiy.adam.transport.withDefaultBuffer
import kotlinx.coroutines.yield
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext

/** Copies up to [limit] bytes, or until EOF if [limit] is null. */
public suspend fun <T> Socket.copyTo(
    transformer: ResponseTransformer<T>,
    buffer: ByteArray,
    limit: Long? = null,
): Long {
    var processed = 0L
    val maxBytes = limit ?: Long.MAX_VALUE
    while (processed < maxBytes && buffer.isNotEmpty()) {
        val toRead = minOf(buffer.size.toLong(), maxBytes - processed).toInt()
        val available = readAvailable(buffer, 0, toRead)
        if (available < 0) break
        if (available > 0) {
            transformer.process(buffer, 0, available)
            processed += available
        }
        yield()
    }
    return processed
}

public suspend fun <T> Socket.copyTo(
    transformer: ResponseTransformer<T>,
    buffer: ByteBuffer,
): Long = copyTo(transformer, buffer, null)

public suspend fun <T> Socket.copyTo(
    transformer: ResponseTransformer<T>,
    buffer: ByteBuffer,
    limit: Long? = null,
): Long {
    val scratch = if (buffer.hasArray() && buffer.remaining() == buffer.array().size) {
        buffer.array()
    } else {
        ByteArray(buffer.remaining())
    }
    return copyTo(transformer, scratch, limit)
}

public suspend fun Socket.readOptionalProtocolString(): String? {
    val prefix = readText(4)
    val length = prefix.toIntOrNull(16)
    return if (length == null || length < 0) readStatus() else readText(length.toLong())
}

/** @throws RequestRejectedException if the length prefix is malformed. */
public suspend fun Socket.readProtocolString(): String {
    val prefix = readText(4)
    val size = prefix.toIntOrNull(16)
    if (prefix.length != 4 || size == null || size < 0) {
        throw RequestRejectedException("Unexpected string length: $prefix")
    }
    return withDefaultBuffer {
        val bytes = if (size <= capacity()) array() else ByteArray(size)
        readFully(bytes, 0, size)
        String(bytes, 0, size, Const.DEFAULT_TRANSPORT_ENCODING)
    }
}

private suspend fun Socket.readText(limit: Long?): String = withDefaultBuffer {
    val transformer = StringResponseTransformer()
    copyTo(transformer, this, limit)
    transformer.transform()
}

public suspend fun Socket.readStatus(): String = readText(null)

public suspend fun Socket.write(request: ByteArray, length: Int? = null) {
    writeFully(request, 0, length ?: request.size)
}

public suspend fun Socket.writeFile(file: File, coroutineContext: CoroutineContext) {
    AsyncFileReader(file, coroutineContext = coroutineContext).use { reader ->
        reader.start()
        reader.copyTo(this)
    }
}

public suspend fun Socket.writeSyncRequest(type: ByteArray, remotePath: String) {
    val path = remotePath.toByteArray(Const.DEFAULT_TRANSPORT_ENCODING)
    withDefaultBuffer {
        put(type)
        putInt(Integer.reverseBytes(path.size))
        put(path)
        compatFlip()
        writeFully(this)
    }
}

public suspend fun Socket.writeSyncV2Request(type: ByteArray, remotePath: String, flags: Int, mode: Int? = null) {
    writeSyncRequest(type, remotePath)
    withDefaultBuffer {
        put(type)
        mode?.let { putInt(Integer.reverseBytes(it)) }
        putInt(Integer.reverseBytes(flags))
        compatFlip()
        writeFully(this)
    }
}

public suspend fun Socket.readTransportResponse(): TransportResponse {
    val status = ByteArray(4)
    readFully(status, 0, status.size)
    val ok = status.contentEquals(Const.Message.OKAY)
    return TransportResponse(ok, if (ok) null else readOptionalProtocolString())
}
