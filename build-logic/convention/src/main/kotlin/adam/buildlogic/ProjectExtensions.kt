package adam.buildlogic

import com.android.build.api.dsl.CommonExtension
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

fun VersionCatalog.library(alias: String) = findLibrary(alias).get()

internal fun Project.configureJvmTarget() {
    extensions.configure<JavaPluginExtension> {
        sourceCompatibility = ProjectConfig.JavaVersion
        targetCompatibility = ProjectConfig.JavaVersion
    }
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions.jvmTarget.set(ProjectConfig.JvmTarget)
    }
}

internal fun configureAndroid(commonExtension: CommonExtension) {
    commonExtension.apply {
        compileSdk {
            version = release(ProjectConfig.COMPILE_SDK) {
                minorApiLevel = ProjectConfig.COMPILE_SDK_MINOR
            }
        }

        defaultConfig.apply {
            minSdk = ProjectConfig.MIN_SDK
        }

        compileOptions.apply {
            sourceCompatibility = ProjectConfig.JavaVersion
            targetCompatibility = ProjectConfig.JavaVersion
        }
    }
}
