package com.malinskiy.adam.request.sync

import com.malinskiy.adam.Const
import com.malinskiy.adam.exception.UnsupportedSyncProtocolException
import com.malinskiy.adam.extension.compatPosition
import com.malinskiy.adam.extension.compatRewind
import com.malinskiy.adam.request.Feature
import com.malinskiy.adam.request.ValidationResponse
import com.malinskiy.adam.request.sync.model.FileEntryV1
import com.malinskiy.adam.request.sync.model.FileEntryV2
import com.malinskiy.adam.transport.Socket
import com.malinskiy.adam.transport.withDefaultBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.time.Instant

internal fun validateRemotePath(path: String): ValidationResponse =
    if (path.toByteArray(Const.DEFAULT_TRANSPORT_ENCODING).size > Const.MAX_REMOTE_PATH_LENGTH) {
        ValidationResponse(false, ValidationResponse.pathShouldNotBeLong())
    } else {
        ValidationResponse.Success
    }

internal fun validateSyncRequest(path: String, features: List<Feature>, required: Feature): ValidationResponse {
    val validation = validateRemotePath(path)
    return when {
        !validation.success -> validation
        required !in features -> ValidationResponse(false, ValidationResponse.missingFeature(required))
        else -> ValidationResponse.Success
    }
}

// LIST entries use the STAT layout followed by a length-prefixed file name.
internal fun decodeV1(buffer: ByteBuffer, name: String?): FileEntryV1 = FileEntryV1(
    mode = buffer.int.toUInt(),
    size = buffer.int.toUInt(),
    mtime = Instant.fromEpochSeconds(buffer.int.toLong()),
    name = name,
)

internal fun decodeV2(buffer: ByteBuffer, name: String?): FileEntryV2 = FileEntryV2(
    error = buffer.int.toUInt(),
    dev = buffer.long.toULong(),
    ino = buffer.long.toULong(),
    mode = buffer.int.toUInt(),
    nlink = buffer.int.toUInt(),
    uid = buffer.int.toUInt(),
    gid = buffer.int.toUInt(),
    size = buffer.long.toULong(),
    atime = Instant.fromEpochSeconds(buffer.long),
    mtime = Instant.fromEpochSeconds(buffer.long),
    ctime = Instant.fromEpochSeconds(buffer.long),
    name = name,
)

internal suspend fun <T> readStat(socket: Socket, id: ByteArray, size: Int, decode: (ByteBuffer, String?) -> T): T =
    withDefaultBuffer {
        socket.readFully(array(), 0, id.size + size)
        if (!array().copyOfRange(0, id.size).contentEquals(id)) throw UnsupportedSyncProtocolException()
        compatPosition(id.size)
        decode(order(ByteOrder.LITTLE_ENDIAN), null)
    }

internal suspend fun <T> readListing(
    socket: Socket,
    id: ByteArray,
    size: Int,
    decode: (ByteBuffer, String?) -> T,
): List<T> = withDefaultBuffer {
    val header = ByteArray(id.size)
    val result = mutableListOf<T>()
    order(ByteOrder.LITTLE_ENDIAN)
    while (true) {
        socket.readFully(header, 0, header.size)
        if (header.contentEquals(Const.Message.DONE)) break
        if (!header.contentEquals(id)) throw UnsupportedSyncProtocolException()
        compatRewind()
        val nameOffset = size + Int.SIZE_BYTES
        socket.readFully(array(), 0, nameOffset)
        val length = getInt(size)
        if (length !in 0..capacity() - nameOffset) throw UnsupportedSyncProtocolException()
        socket.readFully(array(), nameOffset, length)
        result.add(decode(this, String(array(), nameOffset, length, Const.DEFAULT_TRANSPORT_ENCODING)))
    }
    result
}
