import org.gradle.api.Task
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.Copy
import org.gradle.api.tasks.testing.Test
import java.net.URL

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

val enableWhisperCpp = providers.gradleProperty("enableWhisperCpp")
    .map(String::toBoolean)
    .orElse(true)
    .get()

val robolectricSdk = configurations.create("robolectricSdk") {
    isCanBeResolved = true
    isCanBeConsumed = false
}
val robolectricDepsDir = layout.buildDirectory.dir("robolectric-deps")
val prepareRobolectricDeps = tasks.register<Copy>("prepareRobolectricDeps") {
    from(robolectricSdk)
    into(robolectricDepsDir)
    outputs.dir(robolectricDepsDir)
}

tasks.withType<Test>().configureEach {
    dependsOn("prepareRobolectricDeps")
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricDepsDir.get().asFile.absolutePath)
}

android {
    namespace = "com.example.voiceassistant"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.voiceassistant"
        minSdk = 26
        targetSdk = 36
        versionCode = System.getenv("JARVIS_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "1.1.0-kws"
        buildConfigField("boolean", "WHISPER_CPP_ENABLED", enableWhisperCpp.toString())
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_TOOLS=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_CURL=OFF",
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_VULKAN=OFF",
                )
            }
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("offline") {
            dimension = "distribution"
            isDefault = true
            buildConfigField("boolean", "BRIDGE_ENABLED", "false")
        }
        create("bridge") {
            dimension = "distribution"
            buildConfigField("boolean", "BRIDGE_ENABLED", "true")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        getByName("debug") { isMinifyEnabled = false }
    }
    sourceSets { getByName("main") { java.srcDirs("src/main/java") } }
    packaging {
        jniLibs {
            pickFirsts += "**/libsherpa-onnx-jni.so"
            pickFirsts += "**/libjarvis_llama.so"
        }
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    lint { abortOnError = false }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// Only native sherpa libraries are taken from the AAR. Keeping its classes.jar out of Gradle
// avoids the known duplicate-class clash with sherpa-onnx-jvm.
val sherpaRoot = layout.buildDirectory.dir("sherpa-jni")
val sherpaJniRoot = layout.buildDirectory.dir("sherpa-jni/extracted")
val sherpaAar = layout.buildDirectory.file("sherpa-jni/sherpa-onnx-1.13.8.aar")
val extractSherpaJniLibs: TaskProvider<Task> = tasks.register("extractSherpaJniLibs") {
    group = "build"
    outputs.dir(sherpaJniRoot)
    outputs.upToDateWhen { false }
    doLast {
        val archive = sherpaAar.get().asFile
        archive.parentFile.mkdirs()
        if (!archive.isFile || archive.length() == 0L) {
            URL("https://jitpack.io/com/github/k2-fsa/sherpa-onnx/sherpa-onnx/1.13.8/sherpa-onnx-1.13.8.aar")
                .openStream().use { input -> archive.outputStream().use { output -> input.copyTo(output) } }
        }
        val output = sherpaJniRoot.get().asFile
        delete(output)
        copy {
            from(zipTree(archive))
            include("jniLibs/arm64-v8a/*", "jni/arm64-v8a/*", "lib/arm64-v8a/*")
            into(output)
        }
        check(output.walkTopDown().any { it.name == "libsherpa-onnx-jni.so" }) {
            "sherpa-onnx AAR did not contain an arm64-v8a JNI library"
        }
    }
}
android.sourceSets["main"].jniLibs.srcDirs(
    sherpaJniRoot.map { it.dir("jniLibs") },
    sherpaJniRoot.map { it.dir("jni") },
    sherpaJniRoot.map { it.dir("lib") },
)
val whisperCppSource = layout.projectDirectory.dir("src/main/cpp/whisper")
val whisperCppJniRoot = layout.buildDirectory.dir("whisper-jni")
val buildWhisperCpp = tasks.register("buildWhisperCpp") {
    group = "build"
    onlyIf { enableWhisperCpp }
    inputs.dir(whisperCppSource)
    outputs.dir(whisperCppJniRoot)
    doLast {
        check(File(whisperCppSource.asFile, "include/whisper.h").isFile &&
            File(whisperCppSource.asFile, "ggml/src/ggml.c").isFile) {
            "Vendored whisper.cpp v1.7.6 sources are incomplete"
        }
        val ndk = providers.environmentVariable("ANDROID_NDK_HOME").orNull
            ?: providers.environmentVariable("ANDROID_NDK_ROOT").orNull
            ?: android.ndkDirectory.absolutePath
        val output = whisperCppJniRoot.get().asFile
        val build = File(layout.buildDirectory.get().asFile, "whisper-native-build")
        output.mkdirs()
        exec {
            commandLine(
                "cmake", "-S", file("src/main/cpp/whisper-bridge").absolutePath,
                "-B", build.absolutePath,
                "-DWHISPER_SRC_DIR=${whisperCppSource.asFile.absolutePath}",
                "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake",
                "-DANDROID_NDK=$ndk", "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-26",
                "-DCMAKE_BUILD_TYPE=Release", "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${output.absolutePath}/arm64-v8a",
            )
        }
        exec { commandLine("cmake", "--build", build.absolutePath, "--target", "whisper_jni", "--parallel") }
        check(File(output, "arm64-v8a/libwhisper_jni.so").isFile) { "whisper.cpp JNI library was not produced" }
    }
}
android.sourceSets["main"].jniLibs.srcDir(whisperCppJniRoot)
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(extractSherpaJniLibs)
    if (enableWhisperCpp) dependsOn(buildWhisperCpp)
}

// Preserve the repository's real GGUF backend, fetched at a pinned revision rather than vendored.
val llamaCppTag = "b12189"
val llamaCppRoot = layout.buildDirectory.dir("llama-cpp")
val llamaCppSourceDir = llamaCppRoot.map { it.dir("llama.cpp-$llamaCppTag") }
val fetchLlamaCpp: TaskProvider<Task> = tasks.register("fetchLlamaCpp") {
    group = "build"
    outputs.dir(llamaCppSourceDir)
    doLast {
        val source = llamaCppSourceDir.get().asFile
        if (!File(source, "include/llama.h").isFile) {
            val root = llamaCppRoot.get().asFile
            val archive = File(root, "llama.cpp.tar.gz")
            root.mkdirs()
            URL("https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/$llamaCppTag")
                .openStream().use { input -> archive.outputStream().use { output -> input.copyTo(output) } }
            exec { commandLine("tar", "xzf", archive.absolutePath, "-C", root.absolutePath) }
            archive.delete()
        }
        check(File(source, "include/llama.h").isFile) { "Pinned llama.cpp source is incomplete" }
    }
}
android.defaultConfig.externalNativeBuild.cmake.arguments +=
    "-DLLAMA_SRC_DIR=${llamaCppSourceDir.get().asFile.absolutePath}"
tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }
    .configureEach { dependsOn(fetchLlamaCpp) }

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx-jvm:1.13.8")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.6.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.6.2")

    val composeBom = platform("androidx.compose:compose-bom:2023.10.01")
    implementation(composeBom)
    testImplementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.8.0")

    implementation("com.google.dagger:hilt-android:2.57.2")
    kapt("com.google.dagger:hilt-android-compiler:2.57.2")
    kapt("org.jetbrains.kotlin:kotlin-metadata-jvm:2.4.21")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.7.3")
    testImplementation("org.mockito:mockito-core:5.5.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.1.0")
    testImplementation("org.robolectric:robolectric:4.11.1")
    add(robolectricSdk.name, "org.robolectric:android-all-instrumented:14-robolectric-10818077-i7")
    add(robolectricSdk.name, "org.robolectric:android-all-instrumented:13-robolectric-9030017-i4")
    add(robolectricSdk.name, "org.robolectric:android-all-instrumented:9-robolectric-4913185-2-i4")
    testImplementation("androidx.test:core:1.5.0")
    testImplementation("androidx.test.ext:junit:1.1.5")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
