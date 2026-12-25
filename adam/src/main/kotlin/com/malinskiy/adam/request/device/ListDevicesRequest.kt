/*
 * Copyright (C) 2019 Anton Malinskiy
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

package com.malinskiy.adam.request.device

import com.malinskiy.adam.extension.readProtocolString
import com.malinskiy.adam.request.ComplexRequest
import com.malinskiy.adam.request.HostTarget
import com.malinskiy.adam.transport.Socket

public class ListDevicesRequest : ComplexRequest<List<Device>>(target = HostTarget) {
    override fun serialize(): ByteArray = createBaseRequest("devices")

    override suspend fun readElement(socket: Socket): List<Device> = parseDevices(socket.readProtocolString())
}

internal fun parseDevices(response: String): List<Device> = response.lineSequence().mapNotNull { line ->
    val fields = line.split('\t', limit = 3)
    val serial = fields.first().trim()
    if (serial.isEmpty() || fields.size < 2) return@mapNotNull null
    Device(serial, DeviceState.from(fields[1].trim()))
}.toList()

public data class Device(public val serial: String, public val state: DeviceState)

public enum class DeviceState {
    OFFLINE,
    BOOTLOADER,
    DEVICE,
    HOST,
    RECOVERY,
    RESCUE,
    SIDELOAD,
    UNAUTHORIZED,
    AUTHORIZING,
    CONNECTING,
    UNKNOWN,
    ;

    public companion object {
        public fun from(value: String): DeviceState =
            when (value) {
                "offline" -> OFFLINE
                "bootloader" -> BOOTLOADER
                "device" -> DEVICE
                "host" -> HOST
                "recovery" -> RECOVERY
                "rescue" -> RESCUE
                "sideload" -> SIDELOAD
                "unauthorized" -> UNAUTHORIZED
                "authorizing" -> AUTHORIZING
                "connecting" -> CONNECTING
                else -> UNKNOWN
            }
    }
}
