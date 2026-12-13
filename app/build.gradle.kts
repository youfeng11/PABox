import com.android.build.gradle.api.ApkVariantOutput
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.nio.file.Files
import java.util.Properties
import java.io.StringWriter
import org.gradle.process.ExecOperations
import javax.inject.Inject
import java.util.Locale
import com.github.luben.zstd.ZstdOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.PosixFilePermission

buildscript {
    repositories { mavenCentral() }
    dependencies {
        classpath("com.github.luben:zstd-jni:1.5.7-6")
        classpath("org.apache.commons:commons-compress:1.26.1")
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/** Builds a read-only Steam entitlement probe independently of any game bundle. */
abstract class BuildSteamAccountProbe : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty
    @get:Input abstract val ndkRevision: Property<String>
    @get:Input abstract val hostToolchain: Property<String>
    @get:Internal abstract val ndkDirectory: DirectoryProperty
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @get:LocalState abstract val linkDirectory: DirectoryProperty
    @get:Inject protected abstract val execOperations: ExecOperations

    @TaskAction fun compile() {
        val host = hostToolchain.get()
        val clang = ndkDirectory.get().asFile.resolve("toolchains/llvm/prebuilt/$host/bin/" +
            if (host.startsWith("windows")) "clang.exe" else "clang")
        val sources = sourceDirectory.get().asFile
        val output = outputDirectory.get().asFile.apply { mkdirs() }
        val stub = linkDirectory.get().asFile.apply { mkdirs() }.resolve("libc.so.6")
        val flags = listOf("--target=aarch64-linux-gnu", "-fuse-ld=lld", "-shared", "-nostdlib",
            "-ffreestanding", "-fPIC", "-O2", "-fvisibility=hidden", "-Wall", "-Wextra", "-Werror")
        execOperations.exec {
            executable(clang)
            args(flags)
            args("-Wl,-soname,libc.so.6", "-fvisibility=default", "-o", stub, sources.resolve("libc_link_stub.c"))
        }
        execOperations.exec {
            executable(clang)
            args(flags)
            args("-Wl,-e,_start", "-Wl,--no-as-needed", "-o",
                output.resolve("steam-license-probe-arm64.so"), sources.resolve("license_probe.c"), stub)
        }
    }
}

val steamAccountProbe = tasks.register<BuildSteamAccountProbe>("buildSteamAccountProbe") {
    sourceDirectory.set(layout.projectDirectory.dir("src/main/cpp/steam_account"))
    ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
    ndkRevision.set(libs.versions.ndk.get())
    hostToolchain.set(providers.systemProperty("os.name").map { name ->
        when {
            name.lowercase(Locale.ROOT).startsWith("windows") -> "windows-x86_64"
            name.lowercase(Locale.ROOT).startsWith("mac") -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
    })
    outputDirectory.set(layout.buildDirectory.dir("generated/steamAccountAssets"))
    linkDirectory.set(layout.buildDirectory.dir("intermediates/steamAccountLink"))
}

/** Optional local Linux depot; no Steam credentials or user profile are packaged. */
abstract class PrepareSteamGame : DefaultTask() {
    @get:Input
    abstract val requiredFiles: ListProperty<String>

    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val gameDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun prepare() {
        val output = outputDirectory.get().asFile
        check(!output.exists() || output.deleteRecursively()) { "Cannot clear generated game assets" }
        check(output.mkdirs() || output.isDirectory)
        if (!gameDirectory.isPresent) return
        val root = gameDirectory.get().asFile.toPath().toRealPath()
        val required = requiredFiles.get()
        required.forEach { check(Files.isRegularFile(root.resolve(it)) && Files.size(root.resolve(it)) > 0) { "Missing Linux game file: $it" } }
        val elf = ByteArray(20)
        Files.newInputStream(root.resolve("PrisonArchitect.x86_64")).use { input ->
            check(input.read(elf) == elf.size && elf[0] == 127.toByte() &&
                elf.copyOfRange(1, 4).contentEquals("ELF".toByteArray()) &&
                elf[4] == 2.toByte() && elf[5] == 1.toByte() && elf[18] == 62.toByte() && elf[19] == 0.toByte()
            ) { "PrisonArchitect.x86_64 must be a Linux x86-64 ELF" }
        }
        val roots = required.map { it.substringBefore('/') }.distinct() + "PrisonArchitect"
        val files = roots.filter { Files.exists(root.resolve(it), NOFOLLOW_LINKS) }.flatMap { name ->
            Files.walk(root.resolve(name)).use { paths -> paths.filter { !Files.isDirectory(it, NOFOLLOW_LINKS) }.toList() }
        }.sortedBy { root.relativize(it).toString().replace('\\', '/') }
        val assets = output.resolve("steam-game").apply { mkdirs() }
        var bytes = 0L
        assets.resolve("game.tar.zst.part").outputStream().buffered().use { output ->
            ZstdOutputStream(output, 19).setWindowLog(23).setChecksum(true).use { compressed ->
                TarArchiveOutputStream(compressed).use { tar ->
                    tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    for (file in files) {
                        val actual = file.toRealPath()
                        check(actual.startsWith(root) && Files.isRegularFile(actual)) { "Game file points outside its directory: $file" }
                        val name = root.relativize(file).toString().replace('\\', '/')
                        check(name.split('/').none { it.isEmpty() || it == "." || it == ".." || ':' in it })
                        val signature = ByteArray(4)
                        Files.newInputStream(actual).use { it.read(signature) }
                        val binary = signature.contentEquals(byteArrayOf(127, 69, 76, 70)) || (signature[0] == 35.toByte() && signature[1] == 33.toByte())
                        val posixExecutable = try {
                            Files.getPosixFilePermissions(actual).any { it in setOf(PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_EXECUTE) }
                        } catch (_: UnsupportedOperationException) { false }
                        val executable = binary || posixExecutable || name == "PrisonArchitect.x86_64" || name == "PrisonArchitect"
                        val entry = TarArchiveEntry(name).apply {
                            size = Files.size(actual)
                            mode = if (executable) 493 else 420
                            setModTime(0L)
                            setUserId(0L)
                            setGroupId(0L)
                            userName = ""
                            groupName = ""
                        }
                        (tar as org.apache.commons.compress.archivers.ArchiveOutputStream<TarArchiveEntry>).putArchiveEntry(entry)
                        bytes += Files.newInputStream(actual).use { it.copyTo(tar, 64 * 1024) }
                        tar.closeArchiveEntry()
                    }
                }
            }
        }
        val index = Properties().apply {
            setProperty("version", "2")
            setProperty("compression", "zstd")
            setProperty("level", "19")
            setProperty("files", files.size.toString())
            setProperty("bytes", bytes.toString())
        }
        val text = StringWriter().also { index.store(it, null) }.toString()
        assets.resolve("index.properties").writeText(text.lineSequence().filterNot { it.startsWith("#") }.joinToString("\n") + "\n", Charsets.UTF_8)
        logger.lifecycle("Bundled Linux game: ${files.size} files, $bytes bytes (Zstandard level 19)")
    }
}

val gameFiles = providers.fileContents(rootProject.layout.projectDirectory.file("tools/steam-game/required-files.txt"))
    .asText.get().lineSequence().filter { it.isNotBlank() }.toList()

val steamGame = tasks.register<PrepareSteamGame>("prepareSteamGame") {
    requiredFiles.set(gameFiles)
    val source = providers.gradleProperty("steamGameDir").orElse(providers.environmentVariable("PABOX_STEAM_GAME_DIR"))
    gameDirectory.set(layout.dir(source.map { rootProject.file(it) }))
    outputDirectory.set(layout.buildDirectory.dir("generated/steamGameAssets"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(steamAccountProbe, BuildSteamAccountProbe::outputDirectory)
    variant.sources.assets?.addGeneratedSourceDirectory(steamGame, PrepareSteamGame::outputDirectory)
}

val signingPropertiesPath = providers.environmentVariable("PABOX_SIGNING_PROPERTIES").orNull
val signingPropertiesFile = signingPropertiesPath?.let { rootProject.file(it) }
    ?: rootProject.file("signing/keystore.properties")
val signRelease = signingPropertiesFile.isFile
check(signingPropertiesPath == null || signRelease) { "PABOX_SIGNING_PROPERTIES must point to a file" }

android {
    namespace = "com.youfeng.pabox"
    compileSdk = 36
    // Pin the exact NDK the working build used; r27 supports 16 KB page size when
    // opted in via ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES below (Android 15+ requirement).
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.youfeng.pabox"
        buildConfigField("String", "REQUIRED_GAME_FILES", "\"" + gameFiles.joinToString(",") + "\"")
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

    if (signRelease) {
        val signing = Properties().apply {
            signingPropertiesFile.reader(Charsets.UTF_8).use { load(it) }
        }
        fun required(name: String) = requireNotNull(signing.getProperty(name)?.takeIf { it.isNotBlank() }) {
            "Missing $name in the signing properties file"
        }

        signingConfigs.create("release") {
            storeFile = signingPropertiesFile.parentFile.resolve(required("storeFile"))
            storePassword = required("storePassword")
            keyAlias = required("keyAlias")
            keyPassword = signing.getProperty("keyPassword") ?: storePassword
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (signRelease) signingConfig = signingConfigs.getByName("release")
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
            val suffix = if (variantBuildType == "release" && !signRelease) "-unsigned" else ""
            outputFileName = "PABox-$variantBuildType-$variantVersion$suffix.apk"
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
    testRuntimeOnly("com.github.luben:zstd-jni:1.5.7-6@jar")

    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.activity:activity-compose:1.12.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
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
