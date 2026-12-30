import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
}

// The native libraries and the generated KMP bindings are installed by scripts/perseverus-fetch.sh. Gradle never runs Rust.
val sdk = file("prebuilt/kmp")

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

    // One static library per iOS target. The package must be perseverus_sdk.cinterop: nativeMain imports it.
    mapOf<KotlinNativeTarget, String>(
        iosArm64() to "ios-arm64",
        iosSimulatorArm64() to "ios-simulator-arm64",
    ).forEach { (target, dir) ->
        target.compilations.getByName("main").cinterops.create("perseverus_sdk") {
            definitionFile.set(sdk.resolve("cinterop/perseverus_sdk.def"))
            packageName("perseverus_sdk.cinterop")
            includeDirs(sdk.resolve("cinterop/headers"))
            extraOpts("-libraryPath", sdk.resolve("ios/$dir").absolutePath)
        }
    }

    sourceSets {
        commonMain {
            kotlin.srcDir(sdk.resolve("kotlin/commonMain"))
            dependencies {
                implementation(libs.echalote)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.atomicfu)
            }
        }
        jvmMain {
            kotlin.srcDir(sdk.resolve("kotlin/jvmMain"))
            dependencies {
                implementation(libs.jna)
            }
        }
        androidMain {
            kotlin.srcDir(sdk.resolve("kotlin/androidMain"))
            dependencies {
                implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
                implementation(libs.androidx.annotation)
            }
        }
        nativeMain {
            kotlin.srcDir(sdk.resolve("kotlin/nativeMain"))
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.testJunit)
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
tasks.named("jvmTest") {
    inputs.dir("prebuilt/jniLibs")
    inputs.dir("prebuilt/kmp/ios")
}
