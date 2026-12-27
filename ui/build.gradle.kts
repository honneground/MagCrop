import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
    id("com.android.kotlin.multiplatform.library")
}

kotlin {
    android {
        namespace = "magcrop.ui"
        compileSdk { version = release(37) { minorApiLevel = 2 } }
        minSdk = 29
        androidResources.enable = true
        compilerOptions { jvmTarget = JvmTarget.JVM_17 }
    }
    jvm("desktop") { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { browser() }

    // Desktop and web both draw with Skia, so they share the code for image files in skiaMain.
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common { group("skia") { withCompilations { it.target.name == "desktop" || it.target.name == "wasmJs" } } }
    }

    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
        )
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api("org.jetbrains.compose.material3:material3:1.13.0")
            api("org.jetbrains.compose.components:components-resources:1.13.0")
            implementation("com.materialkolor:material-kolor:5.0.1")
        }
        // Android and desktop update themselves. Neither can depend on a source set of the other.
        for (name in listOf("androidMain", "desktopMain")) getByName(name) {
            kotlin.srcDir("src/jvmShared/kotlin")
            dependencies { implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0") }
        }
        wasmJsMain.dependencies { implementation("org.jetbrains.kotlinx:kotlinx-browser:0.5.0") }
    }
}

compose.resources {
    packageOfResClass = "magcrop.ui.resources"
    publicResClass = true
}
