plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.concorde.os.engine"
    compileSdk = 35

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20", "-Wall", "-Wextra", "-O2")
                arguments += listOf("-DANDROID_STL=c++_static")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// Build tawcroot (MIT) and binderd (GPL-3.0) for the Wayondroid Android 13+ rootless engine.
// Only runs on Linux/macOS hosts where bash + NDK clang are available (CI runs on ubuntu-latest).
val isWindowsHost = org.gradle.internal.os.OperatingSystem.current().isWindows
val wayondroidTawcScript = rootProject.file("third_party/wayondroid/tawcroot/build.sh")
if (!isWindowsHost && wayondroidTawcScript.exists()) {
    val ndkDirProvider = androidComponents.sdkComponents.ndkDirectory
    val sdkDirProvider = androidComponents.sdkComponents.sdkDirectory
    for ((abi, scriptAbi) in listOf("arm64-v8a" to "aarch64", "x86_64" to "x86_64")) {
        val buildTask = tasks.register<Exec>("buildTawcroot${scriptAbi.replaceFirstChar { it.uppercase() }}") {
            workingDir = rootProject.projectDir
            doFirst {
                wayondroidTawcScript.setExecutable(true)
                val sdkDir = runCatching { sdkDirProvider.orNull?.asFile }.getOrNull()
                    ?: System.getenv("ANDROID_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
                    ?: System.getenv("ANDROID_SDK_ROOT")?.takeIf { it.isNotBlank() }?.let(::File)
                val ndkDir = runCatching { ndkDirProvider.orNull?.asFile?.path }.getOrNull()
                    ?: System.getenv("ANDROID_NDK_HOME")?.takeIf { it.isNotBlank() }
                    ?: System.getenv("ANDROID_NDK_ROOT")?.takeIf { it.isNotBlank() }
                    ?: sdkDir?.resolve("ndk")
                        ?.listFiles()
                        ?.filter { it.isDirectory }
                        ?.maxByOrNull { it.name }
                        ?.path
                if (sdkDir != null) {
                    environment("ANDROID_HOME", sdkDir.path)
                }
                if (!ndkDir.isNullOrBlank()) {
                    environment("ANDROID_NDK_HOME", ndkDir)
                }
            }
            commandLine("bash", "third_party/wayondroid/tawcroot/build.sh", "--abi=$scriptAbi")
            inputs.file(wayondroidTawcScript)
            inputs.dir(rootProject.file("third_party/wayondroid/tawcroot/src"))
            inputs.dir(rootProject.file("third_party/wayondroid/tawcroot/include"))
            inputs.dir(rootProject.file("third_party/wayondroid/tawcroot/binderd"))
            outputs.file("$projectDir/src/main/jniLibs/$abi/libtawcroot.so")
            outputs.file("$projectDir/src/main/jniLibs/$abi/libbinderd.so")
        }
        tasks.named("preBuild") { dependsOn(buildTask) }
    }
}

dependencies {
    implementation(project(":shared-protocol"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}
