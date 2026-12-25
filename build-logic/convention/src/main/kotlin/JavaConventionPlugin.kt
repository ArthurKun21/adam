import adam.buildlogic.configureJvmTarget
import org.gradle.api.Plugin
import org.gradle.api.Project

@Suppress("unused")
class JavaConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("java")
            pluginManager.apply("adam.code.lint")

            configureJvmTarget()
        }
    }
}
