import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
}

// The native libraries and the generated bindings are built by scripts/perseverus-regen.sh. Gradle never runs Rust.
kotlin {
    jvm()
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.compilations.getByName("main").cinterops.create("perseverus_sdk") {
            definitionFile.set(file("src/nativeInterop/cinterop/perseverus_sdk.def"))
            includeDirs("src/nativeInterop/cinterop/headers")
            extraOpts("-libraryPath", file("prebuilt/ios/${target.name.replace(Regex("([A-Z])"), "-$1").lowercase()}").path)
        }
    }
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
        // Gobley-generated bindings (gobley-uniffi-bindgen 0.2.0 targets UniFFI 0.28.3).
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:atomicfu:0.28.0")
            implementation("com.squareup.okio:okio:3.15.0")
        }
        androidMain.dependencies {
            implementation("androidx.annotation:annotation:1.9.1")
            implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")
        }
        jvmMain.dependencies {
            implementation(libs.jna)
        }
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addStaticSourceDirectory("prebuilt/jniLibs")
    }
}
