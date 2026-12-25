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

import com.malinskiy.adam.annotation.Features
import com.malinskiy.adam.extension.readStatus
import com.malinskiy.adam.extension.writeFile
import com.malinskiy.adam.request.ComplexRequest
import com.malinskiy.adam.request.Feature
import com.malinskiy.adam.request.ValidationResponse
import com.malinskiy.adam.transport.Socket
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.coroutines.CoroutineContext

/**
 * This request requires either Feature.CMD or Feature.ABB_EXEC support on the target device
 * Additionally, support for Feature.APEX is required for installing apex packages
 *
 * @see com.malinskiy.adam.request.device.FetchDeviceFeaturesRequest
 */
@Features(Feature.CMD, Feature.ABB_EXEC, Feature.APEX)
public class StreamingPackageInstallRequest(
    private val pkg: File,
    private val supportedFeatures: List<Feature>,
    private val reinstall: Boolean,
    private val extraArgs: List<String> = emptyList(),
    public val coroutineContext: CoroutineContext = Dispatchers.IO,
) : ComplexRequest<StreamingPackageInstallResult>() {
    override fun validate(): ValidationResponse {
        val message = validatePackage(pkg, supportedFeatures, SUPPORTED_EXTENSIONS)
        return ValidationResponse(message == null, message)
    }

    override fun serialize(): ByteArray {
        val args = buildList {
            add("install")
            addAll(installOptions(supportedFeatures, extraArgs, reinstall))
            add("-S")
            add(pkg.length().toString())
            if (pkg.extension == "apex") add("--apex")
        }
        return createBaseRequest(packageCommand(supportedFeatures, args))
    }

    override suspend fun readElement(socket: Socket): StreamingPackageInstallResult {
        socket.writeFile(pkg, coroutineContext)
        val output = socket.readStatus()
        return StreamingPackageInstallResult(output, output.startsWith("Success"))
    }

    public companion object {
        public val SUPPORTED_EXTENSIONS: Set<String> = setOf("apk", "apex")
    }
}

public data class StreamingPackageInstallResult(public val output: String, public val success: Boolean)
