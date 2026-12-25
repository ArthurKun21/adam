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

import com.malinskiy.adam.annotation.Features
import com.malinskiy.adam.exception.RequestRejectedException
import com.malinskiy.adam.extension.readStatus
import com.malinskiy.adam.request.ComplexRequest
import com.malinskiy.adam.request.Feature
import com.malinskiy.adam.request.ValidationResponse
import com.malinskiy.adam.request.pkg.installOptions
import com.malinskiy.adam.request.pkg.packageCommand
import com.malinskiy.adam.request.pkg.validatePackage
import com.malinskiy.adam.transport.Socket

public class CreateIndividualPackageSessionRequest(
    private val pkg: InstallationPackage,
    private val pkgList: List<InstallationPackage>,
    private val supportedFeatures: List<Feature>,
    private val reinstall: Boolean,
    private val extraArgs: List<String> = emptyList(),
) : ComplexRequest<CreateSessionResponse>() {
    override fun serialize(): ByteArray = createBaseRequest(
        createSessionCommand(pkgList, supportedFeatures, reinstall, extraArgs, pkg),
    )

    override suspend fun readElement(socket: Socket): CreateSessionResponse =
        parseSession(socket.readStatus(), multi = false)
}

@Features(Feature.CMD, Feature.ABB_EXEC)
public class CreateMultiPackageSessionRequest(
    private val pkgList: List<InstallationPackage>,
    private val supportedFeatures: List<Feature>,
    private val reinstall: Boolean,
    private val extraArgs: List<String> = emptyList(),
) : ComplexRequest<CreateSessionResponse>() {
    override fun validate(): ValidationResponse {
        for (pkg in pkgList) {
            for (file in pkg.files) {
                val message = validatePackage(file, supportedFeatures, SUPPORTED_EXTENSIONS) ?: continue
                return ValidationResponse(false, message)
            }
        }
        return ValidationResponse.Success
    }

    override fun serialize(): ByteArray = createBaseRequest(
        createSessionCommand(pkgList, supportedFeatures, reinstall, extraArgs),
    )

    override suspend fun readElement(socket: Socket): CreateSessionResponse =
        parseSession(socket.readStatus(), multi = true)

    public companion object {
        public val SUPPORTED_EXTENSIONS: Set<String> = setOf("apk", "apex")
    }
}

private fun createSessionCommand(
    packages: List<InstallationPackage>,
    features: List<Feature>,
    reinstall: Boolean,
    extraArgs: List<String>,
    individual: InstallationPackage? = null,
): String {
    val args = buildList {
        add("install-create")
        if (individual == null) add("--multi-package")
        addAll(installOptions(features, extraArgs, reinstall))
        if (packages.any { it.containsApex() }) add("--staged")
        if (individual?.containsApex() == true) add("--apex")
    }
    return packageCommand(features, args, allowPm = individual != null)
}

private fun parseSession(response: String, multi: Boolean): CreateSessionResponse {
    val id = response.substringAfter('[', "").substringBefore(']', "")
    if ("Success" !in response || id.isBlank()) {
        val detail = when {
            multi -> ", cause: $response"
            "Success" !in response -> ": $response"
            else -> ""
        }
        throw RequestRejectedException("Failed to create multi-package session$detail")
    }
    return CreateSessionResponse(id, response)
}
