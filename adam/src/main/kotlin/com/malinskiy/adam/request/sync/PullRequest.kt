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
import com.malinskiy.adam.Const
import com.malinskiy.adam.annotation.Features
import com.malinskiy.adam.exception.PullFailedException
import com.malinskiy.adam.request.Feature
import com.malinskiy.adam.request.MultiRequest
import com.malinskiy.adam.request.sync.compat.CompatListFileRequest
import com.malinskiy.adam.request.sync.compat.CompatPullFileRequest
import com.malinskiy.adam.request.sync.compat.CompatStatFileRequest
import com.malinskiy.adam.request.sync.model.FileEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.consumeEach
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlin.coroutines.CoroutineContext

/** Pulls a file or directory. An existing destination directory receives a child named after the source. */
@Features(Feature.SENDRECV_V2, Feature.STAT_V2, Feature.LS_V2)
public class PullRequest(
    private val source: String,
    private val destination: File,
    private val supportedFeatures: List<Feature>,
    override val coroutineContext: CoroutineContext = Dispatchers.IO,
) : MultiRequest<Boolean>(), CoroutineScope {
    override suspend fun execute(androidDebugBridgeClient: AndroidDebugBridgeClient, serial: String?): Boolean {
        val entry = androidDebugBridgeClient.execute(CompatStatFileRequest(source, supportedFeatures), serial)
        if (!entry.exists()) throw PullFailedException("Source $source doesn't exist")
        if (destination.exists() && !destination.isDirectory && !destination.isFile) {
            throw PullFailedException("Destination $destination is not a directory or a file")
        }
        val name = source.trimEnd('/').substringAfterLast('/')
        val target = if (destination.isDirectory && name.isNotEmpty() && name !in Const.SYNC_IGNORED_FILES) {
            child(destination, name)
        } else {
            destination
        }
        return when {
            entry.isDirectory() -> androidDebugBridgeClient.pullFolder(target, serial)
            entry.canPull() -> androidDebugBridgeClient.pullFile(source, target, entry, serial)
            else -> throw PullFailedException("Unsupported source $source: mode=${entry.mode.toString(8)}")
        }
    }

    private fun child(parent: File, name: String): File {
        val file = File(parent, name)
        if (name.isEmpty() || file.name != name || Files.isSymbolicLink(file.toPath())) {
            throw PullFailedException("Invalid destination entry: $name")
        }
        return file
    }

    private fun FileEntry.canPull(): Boolean = isRegularFile() || isCharDevice() || isBlockDevice()

    private suspend fun AndroidDebugBridgeClient.pullFolder(target: File, serial: String?): Boolean {
        val directories = ArrayDeque<Pair<String, File>>()
        directories.add(source to target)
        while (directories.isNotEmpty()) {
            val (remote, local) = directories.removeFirst()
            if (!local.isDirectory && !local.mkdirs()) throw PullFailedException("Cannot create directory $local")
            for (entry in execute(CompatListFileRequest(remote, supportedFeatures), serial)) {
                val name = entry.name ?: continue
                if (name in Const.SYNC_IGNORED_FILES) continue
                if (!entry.isDirectory() && !entry.canPull()) continue
                val path = "${remote.trimEnd('/')}/$name"
                val file = child(local, name)
                if (entry.isDirectory()) {
                    directories.add(path to file)
                } else {
                    if (!pullFile(path, file, entry, serial)) return false
                    Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(entry.mtime.toEpochMilliseconds()))
                }
            }
        }
        return true
    }

    private suspend fun AndroidDebugBridgeClient.pullFile(
        path: String,
        target: File,
        entry: FileEntry,
        serial: String?,
    ): Boolean {
        val request = CompatPullFileRequest(
            path,
            target,
            supportedFeatures,
            this@PullRequest,
            entry.size().toLong(),
            coroutineContext,
        )
        var progress = 0.0
        execute(request, serial).consumeEach { progress = it }
        return progress == 1.0
    }
}
