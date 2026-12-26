import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName = "magcrop"
        browser { commonWebpackConfig { outputFileName = "magcrop.js" } }
        binaries.executable()
    }
    compilerOptions {
        optIn.addAll("androidx.compose.ui.ExperimentalComposeUiApi", "kotlin.js.ExperimentalWasmJsInterop")
    }
    sourceSets.wasmJsMain.dependencies {
        implementation(project(":ui"))
        implementation("org.jetbrains.compose.ui:ui:1.13.0")
        implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
        implementation("org.jetbrains.kotlinx:kotlinx-browser:0.5.0")
    }
}

/** The finished site. Its service worker knows every file, so the app also works offline. */
val site by tasks.registering(Sync::class) {
    from(tasks.named("wasmJsBrowserDistribution"))
    exclude("**/*.map", "**/*.LICENSE.txt")
    into(layout.buildDirectory.dir("site"))
    doLast {
        val root = destinationDir
        val files = root.walk().filter { it.isFile && it.name != "sw.js" }.sortedBy { it.path }.toList()
        val digest = MessageDigest.getInstance("SHA-256")
        files.forEach { digest.update(it.readBytes()) }
        val version = digest.digest().take(8).joinToString("") { "%02x".format(it) }
        val list = files.joinToString(", ") { "\"${it.relativeTo(root).invariantSeparatorsPath}\"" }
        val worker = root.resolve("sw.js")
        worker.writeText(worker.readText().replace("/* files */", list).replace("VERSION", version))
    }
}
