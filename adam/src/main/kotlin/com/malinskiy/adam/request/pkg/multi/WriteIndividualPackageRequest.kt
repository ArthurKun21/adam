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

package com.malinskiy.adam.request.pkg.multi

import com.malinskiy.adam.exception.RequestRejectedException
import com.malinskiy.adam.extension.bashEscape
import com.malinskiy.adam.extension.readStatus
import com.malinskiy.adam.extension.writeFile
import com.malinskiy.adam.request.ComplexRequest
import com.malinskiy.adam.request.Feature
import com.malinskiy.adam.request.pkg.packageCommand
import com.malinskiy.adam.transport.Socket
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.coroutines.CoroutineContext

public class WriteIndividualPackageRequest(
    private val file: File,
    private val supportedFeatures: List<Feature>,
    private val session: String,
    private val coroutineContext: CoroutineContext = Dispatchers.IO,
) : ComplexRequest<String>() {
    override fun serialize(): ByteArray {
        val name = file.name
        val argument = if (Feature.ABB_EXEC in supportedFeatures || name.all { it.isLetterOrDigit() || it in "._-" }) {
            name
        } else {
            name.bashEscape()
        }
        val args = listOf("install-write", "-S", file.length().toString(), session, argument, "-")
        return createBaseRequest(packageCommand(supportedFeatures, args, allowPm = true))
    }

    override suspend fun readElement(socket: Socket): String {
        socket.writeFile(file, coroutineContext)
        val response = socket.readStatus()
        if (!response.contains("Success")) {
            throw RequestRejectedException("Failed to write package $file: $response")
        }

        return response
    }
}
