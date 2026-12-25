package com.malinskiy.adam.request.shell.v2

import com.malinskiy.adam.exception.RequestValidationException
import com.malinskiy.adam.transport.Socket

/** Read one frame in bounded chunks. Only an EXIT frame returns an exit code. */
internal suspend inline fun readShellPacket(
    socket: Socket,
    buffer: ByteArray,
    ignoreUnsupported: Boolean,
    onOutput: (MessageType, Int) -> Unit,
): Int? {
    val type = MessageType.of(socket.readByte().toInt())
    val output = type == MessageType.STDOUT || type == MessageType.STDERR
    if (!output && type != MessageType.EXIT && !ignoreUnsupported) {
        throw RequestValidationException("Unsupported message $type")
    }
    var remaining = socket.readIntLittleEndian()
    if (remaining < 0 || (type == MessageType.EXIT && remaining != 1)) {
        throw RequestValidationException("Invalid $type length: $remaining")
    }
    if (type == MessageType.EXIT) return socket.readByte().toInt() and 0xff
    while (remaining > 0) {
        val count = minOf(buffer.size, remaining)
        socket.readFully(buffer, 0, count)
        if (output) onOutput(type, count)
        remaining -= count
    }
    return null
}
