import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.shilex.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aistudio.rikaai.kqzpmv"
        minSdk = 29
        targetSdk = 36
        versionCode = 3
        versionName = "0.2.1"

        // Include ARM phone ABIs alongside x86_64 so preview emulators can install the APK.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }

        // AdMob: Google's published test IDs unless supplied via Gradle properties.
        fun admob(name: String, test: String) = providers.gradleProperty(name).orNull ?: test
        manifestPlaceholders["admobAppId"] = admob("ADMOB_APP_ID", "ca-app-pub-3940256099942544~3347511713")
        buildConfigField("String", "ADMOB_BANNER_ID", "\"${admob("ADMOB_BANNER_ID", "ca-app-pub-3940256099942544/9214589741")}\"")
        buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"${admob("ADMOB_INTERSTITIAL_ID", "ca-app-pub-3940256099942544/1033173712")}\"")

        // Single-variant configuration matching the upstream standalone github distribution
        // so the APK is emitted at app/build/outputs/apk/debug/app-debug.apk without product flavors.
        buildConfigField("boolean", "ADS", "true")
        buildConfigField("boolean", "PLAY_BILLING", "false")
        buildConfigField("boolean", "AI_SCREEN_CONTROL", "true")
        buildConfigField("String", "STORE", "\"github\"")
    }

    // Do not remove or modify these signingConfigs. They are necessary for building, installing,
    // and updating Android apps in AI Studio.
    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
            storeFile = file(keystorePath)
            storePassword = System.getenv("STORE_PASSWORD")
            keyAlias = "upload"
            keyPassword = System.getenv("KEY_PASSWORD")
        }
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isCrunchPngs = false
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
            // AI Studio.
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
            // AI Studio.
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // SpeexDSP's echo canceller (BSD), built from src/main/cpp.
    ndkVersion = "27.0.12077973"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Android calls such as Log do nothing in local unit tests instead of throwing.
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = true
    }

    sourceSets["main"].java.directories.add("src/github/java")
    sourceSets["main"].kotlin.directories.add("src/github/java")
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material3)
    implementation(libs.okhttp)
    // On-device wake word (openWakeWord ONNX models), MIT licence.
    implementation(libs.onnxruntime.android)
    // Offline speech for local commands (Vosk, Apache 2.0); the model comes from fetchVoskModel.
    implementation(libs.vosk.android)
    debugImplementation(libs.androidx.compose.ui.tooling)
    // Usage statistics (opt-in, allowlisted events only; see data/UsageStats).
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.analytics)
    // Ads and Google's consent form.
    implementation(libs.play.services.ads)
    implementation(libs.ump)
    testImplementation(libs.junit)
    // Android's own org.json is a stub in local unit tests.
    testImplementation(libs.org.json)
}

// Vosk's small Indian-English model (Apache 2.0, 36 MB zip): too big for git, so it is
// downloaded once at build time and checked against a pinned SHA-256.
abstract class FetchVoskModelTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.Input
    abstract val modelName: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val expectedSha256: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Internal
    abstract val zipFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputDir: org.gradle.api.file.DirectoryProperty

    @org.gradle.api.tasks.TaskAction
    fun fetch() {
        val out = outputDir.get().asFile
        if (out.resolve("vosk/am/final.mdl").exists()) return
        val name = modelName.get()
        val expected = expectedSha256.get()
        val zip = zipFile.get().asFile
        zip.parentFile.mkdirs()
        if (!zip.exists()) {
            URI("https://alphacephei.com/vosk/models/$name.zip").toURL().openStream().use { input ->
                zip.outputStream().use { input.copyTo(it) }
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(zip.readBytes())
            .joinToString("") { "%02x".format(it) }
        check(digest == expected) { "Vosk model download doesn't match its pinned hash ($digest)" }
        out.mkdirs()
        val baseCanonical = out.canonicalFile.toPath()
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val entryName = entry.name
                if (!entry.isDirectory && !entryName.endsWith("/README") && entryName != "README") {
                    val mapped = entryName.replaceFirst(name, "vosk")
                    val dest = out.resolve(mapped).canonicalFile
                    check(dest.toPath().startsWith(baseCanonical)) { "Unsafe zip entry: $entryName" }
                    dest.parentFile.mkdirs()
                    dest.outputStream().use { zis.copyTo(it) }
                }
                zis.closeEntry()
            }
        }
    }
}

val fetchVoskModel = tasks.register<FetchVoskModelTask>("fetchVoskModel") {
    modelName.set("vosk-model-small-en-in-0.4")
    expectedSha256.set("20663dcac4d5cb783a579c54d98339344a688e4ec6e1b4a4b059fd1235454cc7")
    zipFile.set(layout.buildDirectory.file("tmp/fetchVoskModel/vosk-model-small-en-in-0.4.zip"))
    outputDir.set(layout.buildDirectory.dir("generated/vosk-assets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchVoskModel, FetchVoskModelTask::outputDir)
    }
}

// Firebase config (app/google-services.json) is optional; without it usage statistics stay off.
if (file("google-services.json").exists()) apply(plugin = "com.google.gms.google-services")
