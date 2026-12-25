import adam.buildlogic.configureJvmTarget
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType
import org.gradle.testing.jacoco.tasks.JacocoReport
import org.jetbrains.kotlin.gradle.dsl.KotlinProjectExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

@Suppress("unused")
class JvmConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.jvm")
            pluginManager.apply("adam.code.lint")

            extensions.configure<KotlinProjectExtension> {
                explicitApi()
            }

            configureJvmTarget()

            tasks.withType<KotlinCompile>().configureEach {
                compilerOptions {
                    freeCompilerArgs.addAll(
                        "-opt-in=kotlinx.coroutines.DelicateCoroutinesApi",
                        "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
                        "-opt-in=kotlinx.serialization.ExperimentalSerializationApi",
                    )
                }
            }

            pluginManager.withPlugin("jacoco") {
                tasks.withType<JacocoReport>().configureEach {
                    reports {
                        xml.required.set(true)
                    }
                }
            }
        }
    }
}
