import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        optIn.add("androidx.compose.ui.ExperimentalComposeUiApi")
    }
}

dependencies {
    implementation(project(":ui"))
    implementation("org.jetbrains.compose.ui:ui:1.13.0")
    implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("io.github.vinceglb:filekit-dialogs:0.17.1")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.compose.ui:ui-test:1.13.0")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
}

compose.desktop {
    application {
        mainClass = "magcrop.desktop.MainKt"
        // For the update check.
        jvmArgs("-Dmagcrop.version=${providers.gradleProperty("magcrop.version").get()}")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "MagCrop"
            packageVersion = providers.gradleProperty("magcrop.version").get()
            description = "Magnetic image cropping"
            // Suggested by the suggestRuntimeModules task.
            modules("java.instrument", "jdk.security.auth", "jdk.unsupported")
            // macOS does not accept versions below 1.
            macOS { packageVersion = "1.0.0" }
            windows { iconFile = file("icons/icon.ico") }
            linux { iconFile = file("icons/icon.png") }
        }
    }
}
