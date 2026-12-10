import com.android.build.gradle.api.ApkVariantOutput
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import groovy.json.JsonSlurper
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/** Fetch the pinned Steam seed once and expose it as generated APK assets. */
abstract class PrepareSteamClient : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val runtimeManifest: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:LocalState
    abstract val archiveCache: DirectoryProperty

    @get:Internal
    abstract val offline: Property<Boolean>

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    @TaskAction
    fun prepare() {
        val manifest = JsonSlurper().parse(runtimeManifest.get().asFile) as Map<*, *>
        val client = (manifest["packages"] as List<*>).map { it as Map<*, *> }
            .single { it["format"] == "valve-zip" }
        val hash = client["sha256"] as String
        val size = (client["size"] as Number).toLong()
        val origin = client["url"] as String
        val cache = archiveCache.get().asFile.apply { mkdirs() }
        val archive = File(cache, hash)
        fun valid(file: File) = file.isFile && file.length() == size && digest(file) == hash
        if (!valid(archive)) {
            check(!offline.get()) { "Steam client is not cached; run prepareSteamClient once without --offline" }
            val base = "https://client-update.steamstatic.com/"
            require(origin.startsWith(base)) { "Unexpected Steam client source" }
            val filename = origin.removePrefix(base)
            val sources = listOf(base, "https://client-update.akamai.steamstatic.com/",
                "https://client-update.fastly.steamstatic.com/")
            val partial = File(cache, "$hash.part")
            var lastFailure: Exception? = null
            for (source in sources) {
                try {
                    logger.lifecycle("Downloading Steam client from ${URL(source).host}")
                    val connection = URL(source + filename).openConnection() as HttpURLConnection
                    connection.connectTimeout = 20_000
                    connection.readTimeout = 30_000
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    try {
                        check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
                        connection.inputStream.use { input -> partial.outputStream().use { input.copyTo(it) } }
                    } finally {
                        connection.disconnect()
                    }
                    check(valid(partial)) { "Steam client size or SHA-256 mismatch" }
                    Files.move(partial.toPath(), archive.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                    lastFailure = null
                    break
                } catch (failure: Exception) {
                    lastFailure = failure
                    partial.delete()
                    logger.warn("Steam client source failed: ${failure.message}")
                }
            }
            if (lastFailure != null) throw GradleException("Cannot prepare the bundled Steam client", lastFailure)
        }
        val output = outputDirectory.get().asFile.resolve("steam-client").apply { mkdirs() }
        archive.copyTo(output.resolve("$hash.zip.part"), overwrite = true)
        output.listFiles()?.filter { it.name.endsWith(".part") && it.name != "$hash.zip.part" }
            ?.forEach { it.delete() }
    }
}

val steamClient = tasks.register<PrepareSteamClient>("prepareSteamClient") {
    runtimeManifest.set(layout.projectDirectory.file("src/main/assets/steam-runtime-1.json"))
    outputDirectory.set(layout.buildDirectory.dir("generated/steamClientAssets"))
    archiveCache.set(rootProject.layout.projectDirectory.dir(".gradle/steam-client"))
    offline.set(gradle.startParameter.isOffline)
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(steamClient, PrepareSteamClient::outputDirectory)
}

android {
    namespace = "com.youfeng.pabox"
    compileSdk = 36
    // Pin the exact NDK the working build used; r27 supports 16 KB page size when
    // opted in via ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES below (Android 15+ requirement).
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.youfeng.pabox"
        minSdk = 30
        targetSdk = 35
        versionCode = 4
        versionName = "0.1.4"
        multiDexEnabled = true
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                // ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON => link with
                // -Wl,-z,max-page-size=16384 so our libs load on 16 KB-page devices.
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                )
            }
        }
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    packaging {
        jniLibs {
            // Standalone executables need a filesystem path after installation.
            useLegacyPackaging = true
        }
    }

    androidResources {
        noCompress += "part" // Already-compressed runtime archive chunks.
    }

    buildFeatures {
        compose = true
        buildConfig = true   // expose BuildConfig.VERSION_NAME/CODE (used in the launch-config log)
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Test-cycle convenience: debug-signed release so adb install -r replaces the
            // debug build without wiping app data. Real distribution re-signs anyway.
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isJniDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    applicationVariants.all {
        val variantBuildType = buildType.name
        val variantVersion = versionName
        outputs.withType<ApkVariantOutput>().configureEach {
            outputFileName = "PABox-$variantBuildType-$variantVersion.apk"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    implementation(project(":gamepatch"))
    testImplementation("junit:junit:4.13.2")

    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.activity:activity-compose:1.12.0")
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.core:core:1.12.0")
    implementation("org.apache.commons:commons-compress:1.26.1")
    implementation("com.github.omicronapps:7-Zip-JBinding-4Android:Release-16.02-2.03")
    implementation("org.tukaani:xz:1.11")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.80.2")
    // The Android archive streams need the AAR variant with native zstd libraries.
    implementation("com.github.luben:zstd-jni:1.5.7-6@aar")
}
