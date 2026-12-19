import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
}

// The native libraries and the generated bindings are built by scripts/perseverus-fetch.sh. Gradle never runs Rust.
kotlin {
    jvm()
    android {
        namespace = "io.bluewallet.blueberry.perseverus"
        compileSdk {
            version =
                release(
                    libs.versions.android.compileSdk
                        .get()
                        .toInt(),
                ) {
                    minorApiLevel =
                        libs.versions.android.compileSdkMinor
                            .get()
                            .toInt()
                }
        }
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }
    sourceSets {
        commonMain.dependencies {
            implementation(libs.echalote)
            implementation(libs.kotlinx.coroutines.core)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.testJunit)
        }
        androidMain.dependencies {
            implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
        }
        jvmMain.dependencies {
            implementation(libs.jna)
        }
    }
}

androidComponents {
    onVariants { variant ->
        // Fail the build instead of silently shipping an APK without the native libraries.
        val jniLibs = requireNotNull(variant.sources.jniLibs) { "the Android variant has no jniLibs source set" }
        jniLibs.addStaticSourceDirectory("prebuilt/jniLibs")
    }
}

// PrebuiltLibrariesTest reads these files, so a change to them must rerun it.
tasks.named("jvmTest") { inputs.dir("prebuilt/jniLibs") }
