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

package com.malinskiy.adam.request.sync.v1

import com.malinskiy.adam.Const
import com.malinskiy.adam.extension.writeSyncRequest
import com.malinskiy.adam.request.ComplexRequest
import com.malinskiy.adam.request.ValidationResponse
import com.malinskiy.adam.request.sync.decodeV1
import com.malinskiy.adam.request.sync.model.FileEntryV1
import com.malinskiy.adam.request.sync.readListing
import com.malinskiy.adam.request.sync.validateRemotePath
import com.malinskiy.adam.transport.Socket

public class ListFileRequest(
    private val remotePath: String,
) : ComplexRequest<List<FileEntryV1>>() {

    override fun validate(): ValidationResponse = validateRemotePath(remotePath)

    override suspend fun readElement(socket: Socket): List<FileEntryV1> {
        socket.writeSyncRequest(Const.Message.LIST_V1, remotePath)

        return readListing(socket, Const.Message.DENT_V1, 12, ::decodeV1)
    }

    override fun serialize(): ByteArray = createBaseRequest("sync:")
}
