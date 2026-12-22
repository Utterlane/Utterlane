import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val sherpaOnnxVersion = "1.12.23"
val aarFile = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaOnnxVersion.aar").asFile

// Explicit local-only input. The normal dependency graph contains no model or runtime download.
val assistantRuntimeDir = providers.gradleProperty("assistantRuntimeDir").orNull?.let { directory ->
    val path = File(directory)
    require(path.isAbsolute && path.isDirectory) { "assistantRuntimeDir must be an absolute directory" }
    val files = mapOf(
        "needle3.cact" to "c9d915eca282ed42d1a09b143b592adb4cc6744ffe2d294adf5cfc5548170c38",
        "libcactus.a" to "c46f6455475f7af2c03490ad4f2723f5fe928c90096e1b23aaec4b00493b59ea",
        "cactus.h" to "79d1afac0ae2945590b55253de71a69c4e8ac79bd4e7d5d53bafd4ece36bab1b"
    )
    for ((name, expected) in files) {
        val source = path.resolve(name)
        require(source.isFile) { "Missing Assistant input: $name" }
        val sha = MessageDigest.getInstance("SHA-256")
        source.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                sha.update(buffer, 0, size)
            }
        }
        val actual = sha.digest().joinToString("") { "%02x".format(it) }
        require(actual == expected) { "Unexpected SHA-256 for Assistant input: $name" }
    }
    path
}

abstract class CopyCrispNotices : Sync() {
    // A task-owned output keeps the producer attached to AGP's generated assets.
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
}

val copyAssistantAssets = assistantRuntimeDir?.let { path ->
    tasks.register<CopyCrispNotices>("copyAssistantAssets") {
        outputDirectory.set(layout.buildDirectory.dir("generated/assistantAssets"))
        into(outputDirectory)
        from(path.resolve("needle3.cact")) { into("assistant") }
        from(rootProject.file("LICENSE")) { into("assistant"); rename { "LICENSE.txt" } }
    }
}

val copyCrispNotices = tasks.register<CopyCrispNotices>("copyCrispNotices") {
    val source = rootProject.file(".native-cache/crispasr")
    outputDirectory.set(layout.buildDirectory.dir("generated/crispNotices"))
    from(source) {
        include("LICENSE", "THIRD_PARTY_NOTICES.txt")
        into("crispasr")
    }
    from("src/main/cpp/whistle/engine") {
        include("LICENSE", "NOTICE")
        into("native-licenses/whistle")
    }
    into(outputDirectory)
    doFirst { check(source.resolve("THIRD_PARTY_NOTICES.txt").isFile) { "Run python tools/prepare_native.py first" } }
}

tasks.register("checkSherpaOnnxAar") {
    doLast {
        if (!aarFile.exists()) {
            throw GradleException(
                "sherpa-onnx AAR not found at: $aarFile\n" +
                "Run python tools/build_sherpa.py first to build it from source."
            )
        }
    }
}

tasks.named("preBuild") {
    dependsOn("checkSherpaOnnxAar")
}

android {
    ndkVersion = "28.2.13676358"
    namespace = "io.github.lrq3000.utterlane"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.lrq3000.utterlane"
        minSdk = 26
        targetSdk = 36
        versionCode = 248
        versionName = "2.10.1"
        manifestPlaceholders["appDisplayLabel"] = "@string/app_name"
        manifestPlaceholders["accessibilityDisplayLabel"] = "@string/accessibility_service_label"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Only include arm64-v8a for modern phones (~50% smaller APK)
        // Remove this filter if you need to support older 32-bit devices or emulators
        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                targets += listOf("utterlane_crisp", "utterlane_whistle")
                arguments += "-DANDROID_STL=c++_static"
            }
        }
    }

    // F-Droid supplies its own signature. Local/CI release signing is opt-in;
    // partial credentials must fail rather than silently produce an unsigned APK.
    val signingNames = listOf("UTTERLANE_KEYSTORE", "UTTERLANE_STORE_PASSWORD", "UTTERLANE_KEY_ALIAS", "UTTERLANE_KEY_PASSWORD")
    val signingValues = signingNames.associateWith { System.getenv(it) }
    val hasSigning = signingValues.values.any { !it.isNullOrBlank() }
    if (hasSigning) {
        require(signingValues.values.all { !it.isNullOrBlank() }) {
            "Release signing requires all four UTTERLANE_* signing environment variables"
        }
        signingConfigs.create("release") {
            storeFile = file(signingValues.getValue("UTTERLANE_KEYSTORE")!!)
            storePassword = signingValues.getValue("UTTERLANE_STORE_PASSWORD")
            keyAlias = signingValues.getValue("UTTERLANE_KEY_ALIAS")
            keyPassword = signingValues.getValue("UTTERLANE_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            // Optional local QA identity prevents parallel emulator runs replacing
            // each other's data. A persisted QA property cannot rename releases.
            applicationIdSuffix = providers.gradleProperty("qaApplicationIdSuffix").getOrElse("")
            if (applicationIdSuffix == ".assistantpoc") {
                manifestPlaceholders["appDisplayLabel"] = "Utterlane Assistant POC"
                manifestPlaceholders["accessibilityDisplayLabel"] = "Utterlane Assistant POC Text Input"
            }
            if (assistantRuntimeDir != null) externalNativeBuild.cmake {
                targets += "utterlane_assistant"
                arguments += "-DUTTERLANE_ASSISTANT_RUNTIME_DIR=${assistantRuntimeDir.invariantSeparatorsPath}"
            }
        }
        release {
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        viewBinding = true
    }
    // JVM Android tests execute routing adapters on several SDK levels without
    // booting an emulator or initializing the app's native recognition models.
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "1g"
            it.systemProperty("robolectric.dependency.repo.url", "https://repo.maven.apache.org/maven2")
            // Android 16's simulated shared-memory setup uses this JDK access
            // bridge. These flags affect the test JVM only, never the APK.
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED", "-XX:+EnableDynamicAgentLoading")
        }
    }
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" }
    }
    if (assistantRuntimeDir != null) androidResources.noCompress += "cact"

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

androidComponents {
    onVariants { variant ->
        // AGP 9 distinguishes generated assets and carries their producer dependency.
        variant.sources.assets?.addGeneratedSourceDirectory(copyCrispNotices) { it.outputDirectory }
        if (variant.buildType == "debug" && copyAssistantAssets != null)
            variant.sources.assets?.addGeneratedSourceDirectory(copyAssistantAssets) { it.outputDirectory }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21
    }
}

dependencies {
    implementation(project(":transcribe-native"))
    // Source-built sherpa JNI/bindings + official Maven Central ONNX Runtime.
    implementation(files(aarFile))

    // AndroidX Core
    // Align direct dependencies with SimpleStorage's AndroidX requirements.
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.paging:paging-runtime-ktx:3.3.6")
    implementation("androidx.paging:paging-compose:3.3.6")

    // Storage Access Framework helpers (also brings fragment-ktx 1.8.9).
    implementation("com.anggrayudi:storage:3.1.0")

    // Jetpack DataStore
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // Compose
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // OkHttp for model download
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("io.mockk:mockk:1.13.13")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
