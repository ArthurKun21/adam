package com.malinskiy.adam.request.pkg

import com.malinskiy.adam.extension.bashEscape
import com.malinskiy.adam.request.Feature
import com.malinskiy.adam.request.ValidationResponse
import com.malinskiy.adam.request.abb.abbExecCommand
import java.io.File

internal fun packageCommand(features: List<Feature>, args: List<String>, allowPm: Boolean = false): String {
    if (Feature.ABB_EXEC in features) return abbExecCommand(listOf("package") + args)
    val command = if (allowPm && Feature.CMD !in features) "exec:pm" else "exec:cmd package"
    return "$command ${args.joinToString(" ")}"
}

internal fun installOptions(features: List<Feature>, extraArgs: List<String>, reinstall: Boolean): List<String> =
    buildList {
        // ABB passes arguments directly, whereas the legacy transport invokes a shell.
        if (Feature.ABB_EXEC in features) addAll(extraArgs) else extraArgs.mapTo(this) { it.bashEscape() }
        if (reinstall) add("-r")
    }

internal fun validatePackage(file: File, features: List<Feature>, extensions: Set<String>): String? = when {
    !file.exists() -> ValidationResponse.packageShouldExist(file)

    !file.isFile -> ValidationResponse.packageShouldBeRegularFile(file)

    Feature.ABB_EXEC !in features && Feature.CMD !in features ->
        ValidationResponse.missingEitherFeature(Feature.ABB_EXEC, Feature.CMD)

    file.extension == "apex" && Feature.APEX !in features -> ValidationResponse.missingFeature(Feature.APEX)

    file.extension !in extensions -> ValidationResponse.packageShouldBeSupportedExtension(file, extensions)

    else -> null
}
