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
import com.malinskiy.adam.extension.readStatus
import com.malinskiy.adam.request.ComplexRequest
import com.malinskiy.adam.request.Feature
import com.malinskiy.adam.request.pkg.packageCommand
import com.malinskiy.adam.transport.Socket

public class InstallCommitRequest(
    private val parentSession: String,
    private val supportedFeatures: List<Feature>,
    private val abandon: Boolean = false,
) : ComplexRequest<String>() {
    override fun serialize(): ByteArray {
        val command = if (abandon) "install-abandon" else "install-commit"
        return createBaseRequest(packageCommand(supportedFeatures, listOf(command, parentSession), allowPm = true))
    }

    override suspend fun readElement(socket: Socket): String {
        val result = socket.readStatus()
        // Rather than checking for success, we check for Failure since some implementations of PackageManagerShellCommand ignore the
        // logSuccess=true in doCommitSession
        if (result.contains("Failure")) {
            throw RequestRejectedException("Failed to finalize session $parentSession: $result")
        }

        return result
    }
}
