import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    kotlin("multiplatform")
}

kotlin {
    explicitApi()
    // The Android app uses this module, so the bytecode stays at 17.
    jvm { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { browser() }
    sourceSets.jvmTest.dependencies { implementation(kotlin("test")) }
}

tasks.named<Test>("jvmTest") {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
    // The accuracy tests are independent, so run them in parallel.
    systemProperty("junit.jupiter.execution.parallel.enabled", "true")
    systemProperty("junit.jupiter.execution.parallel.mode.default", "concurrent")
    testLogging { showStandardStreams = true }
}
