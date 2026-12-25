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

package com.malinskiy.adam.request.sync

import com.malinskiy.adam.AndroidDebugBridgeClient
import com.malinskiy.adam.annotation.Features
import com.malinskiy.adam.exception.PushFailedException
import com.malinskiy.adam.extension.bashEscape
import com.malinskiy.adam.request.Feature
import com.malinskiy.adam.request.MultiRequest
import com.malinskiy.adam.request.shell.v1.ShellCommandRequest
import com.malinskiy.adam.request.sync.compat.CompatPushFileRequest
import com.malinskiy.adam.request.sync.compat.CompatStatFileRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.consumeEach
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.CoroutineContext

/** Pushes a file or directory. An existing destination directory receives a child named after the source. */
@Features(Feature.SENDRECV_V2, Feature.STAT_V2, Feature.LS_V2)
public class PushRequest(
    private val source: File,
    private val destination: String,
    private val supportedFeatures: List<Feature>,
    private val mode: String = "0777",
    override val coroutineContext: CoroutineContext = Dispatchers.IO,
) : MultiRequest<Boolean>(), CoroutineScope {
    override suspend fun execute(androidDebugBridgeClient: AndroidDebugBridgeClient, serial: String?): Boolean {
        if (!source.exists()) throw PushFailedException("Source $source doesn't exist")
        if (!source.isFile && !source.isDirectory) {
            throw PushFailedException("Source $source is not a directory or a file")
        }
        val entry = androidDebugBridgeClient.execute(CompatStatFileRequest(destination, supportedFeatures), serial)
        val target = when {
            entry.isDirectory() -> "${destination.trimEnd('/')}/${source.name}"

            entry.isRegularFile() && source.isDirectory ->
                throw PushFailedException("Can't push folder $source: target $destination is a file")

            entry.isRegularFile() || !entry.exists() -> destination

            else -> throw PushFailedException("Unsupported target $destination: mode=${entry.mode.toString(8)}")
        }
        return if (source.isFile) {
            androidDebugBridgeClient.pushFile(source, target, serial)
        } else {
            androidDebugBridgeClient.pushFolder(target.trimEnd('/'), serial)
        }
    }

    private suspend fun AndroidDebugBridgeClient.pushFolder(target: String, serial: String?): Boolean {
        val dirs = mutableListOf(target)
        val files = mutableListOf<Pair<File, String>>()
        val pending = ArrayDeque<Pair<File, String>>()
        pending.add(source to target)
        while (pending.isNotEmpty()) {
            val (local, remote) = pending.removeFirst()
            val children = local.listFiles() ?: throw PushFailedException("Cannot list directory $local")
            for (file in children) {
                if (Files.isSymbolicLink(file.toPath())) continue
                val path = "$remote/${file.name}"
                when {
                    file.isDirectory -> {
                        dirs.add(path)
                        pending.add(file to path)
                    }

                    file.isFile -> files.add(file to path)
                }
            }
        }
        if (!createRemoteDirectories(dirs, serial)) return false
        return files.all { (file, path) -> pushFile(file, path, serial) }
    }

    private suspend fun AndroidDebugBridgeClient.createRemoteDirectories(dirs: List<String>, serial: String?): Boolean {
        val prefix = "mkdir -p"
        val command = StringBuilder(prefix)
        var size = prefix.length
        for (dir in dirs) {
            val arg = " ${dir.bashEscape()}"
            val bytes = arg.toByteArray().size
            if (size > prefix.length && size + bytes > 4096) {
                if (execute(ShellCommandRequest(command.toString()), serial).exitCode != 0) return false
                command.setLength(prefix.length)
                size = prefix.length
            }
            command.append(arg)
            size += bytes
        }
        return execute(ShellCommandRequest(command.toString()), serial).exitCode == 0
    }

    private suspend fun AndroidDebugBridgeClient.pushFile(file: File, path: String, serial: String?): Boolean {
        val request = CompatPushFileRequest(file, path, supportedFeatures, this@PushRequest, mode, coroutineContext)
        var progress = 0.0
        execute(request, serial).consumeEach { progress = it }
        return progress == 1.0
    }
}
