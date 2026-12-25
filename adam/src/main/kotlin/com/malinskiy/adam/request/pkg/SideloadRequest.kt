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

package com.malinskiy.adam.request.pkg

import com.malinskiy.adam.Const
import com.malinskiy.adam.exception.RequestRejectedException
import com.malinskiy.adam.request.ComplexRequest
import com.malinskiy.adam.request.ValidationResponse
import com.malinskiy.adam.transport.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

internal fun validateSideload(pkg: File): ValidationResponse = when {
    !pkg.exists() -> ValidationResponse(false, ValidationResponse.packageShouldExist(pkg))
    !pkg.isFile -> ValidationResponse(false, ValidationResponse.packageShouldBeRegularFile(pkg))
    else -> ValidationResponse.Success
}

public class SideloadRequest(
    private val pkg: File,
) : ComplexRequest<Boolean>() {
    private val blockSize: Int = Const.MAX_FILE_PACKET_LENGTH
    public val buffer: ByteArray = ByteArray(blockSize)

    override suspend fun readElement(socket: Socket): Boolean = withContext(Dispatchers.IO) {
        RandomAccessFile(pkg, "r").use { file ->
            val size = file.length()
            val command = ByteArray(8)
            while (true) {
                socket.readFully(command, 0, command.size)
                if (command.contentEquals(Const.Message.DONEDONE)) break
                if (command.contentEquals(Const.Message.FAILFAIL)) return@withContext false
                val block = command.decodeToString()
                val offset = block.toLongOrNull()?.times(blockSize)
                if (offset == null || offset !in 0 until size) {
                    throw RequestRejectedException("Invalid sideload block $block for $size bytes")
                }
                val length = minOf(size - offset, blockSize.toLong()).toInt()
                file.seek(offset)
                file.readFully(buffer, 0, length)
                socket.writeFully(buffer, 0, length)
            }
        }
        true
    }

    override fun validate(): ValidationResponse = validateSideload(pkg)

    override fun serialize(): ByteArray = createBaseRequest("sideload-host:${pkg.length()}:$blockSize")
}
