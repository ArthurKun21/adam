plugins {
    id("adam.compose.desktop")
}

dependencies {
    implementation(project(":adam"))

    implementation(libs.compose.material3)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.coil.compose)

    implementation(libs.coroutines.swing)
    implementation(libs.kotlinx.datetime)

    implementation(libs.logcat)

    testImplementation(libs.junit4)
}

compose.desktop {
    application {
        mainClass = "com.arthurkun21.adam.samples.desktop.MainKt"

        nativeDistributions {
            packageName = "adam-desktop-sample"
        }
    }
}
