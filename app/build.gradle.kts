import com.android.build.api.variant.BuildConfigField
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
        classpath(libs.zstd)
        classpath(libs.compress)
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val verifyHuskRuntime = tasks.register<Exec>("verifyHuskRuntime") {
    group = "verification"
    description = "Verify that the bundled Husk binaries match their source build record"
    workingDir(rootProject.projectDir)
    commandLine(
        if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3",
        "tools/steam-graphics/prepare-husk.py", "--check",
    )
}
tasks.named("preBuild").configure { dependsOn(verifyHuskRuntime) }

/** Build the Linux helpers for the ARM64 Steam probe and the x86-64 game. */
abstract class BuildSteamHelpers : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val workshopSource: RegularFileProperty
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
        val flags = listOf("-fuse-ld=lld", "-shared", "-nostdlib", "-fPIC", "-O2",
            "-fvisibility=hidden", "-Wall", "-Wextra", "-Werror")
        val armFlags = flags + listOf("--target=aarch64-linux-gnu", "-ffreestanding")
        execOperations.exec {
            executable(clang)
            args(armFlags)
            args("-Wl,-soname,libc.so.6", "-fvisibility=default", "-o", stub, sources.resolve("libc_link_stub.c"))
        }
        execOperations.exec {
            executable(clang)
            args(armFlags)
            args("-Wl,-e,_start", "-Wl,--no-as-needed", "-o",
                output.resolve("steam-license-probe-arm64.so"), sources.resolve("license_probe.c"), stub)
        }
        // This is a guest ELF loaded by Box64. Android must not select an x86-64 app ABI for it.
        execOperations.exec {
            executable(clang)
            args(flags)
            args("--target=x86_64-linux-gnu", "-Wl,-soname,steam-workshop-link.so", "-s",
                "-o", output.resolve("steam-workshop-link-x86_64.so"), workshopSource.get().asFile)
        }
    }
}

val steamHelpers = tasks.register<BuildSteamHelpers>("buildSteamHelpers") {
    sourceDirectory.set(layout.projectDirectory.dir("src/main/cpp/steam_account"))
    workshopSource.set(layout.projectDirectory.file("src/main/cpp/steam_workshop_link.c"))
    ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
    ndkRevision.set(libs.versions.ndk.get())
    hostToolchain.set(providers.systemProperty("os.name").map { name ->
        when {
            name.lowercase(Locale.ROOT).startsWith("windows") -> "windows-x86_64"
            name.lowercase(Locale.ROOT).startsWith("mac") -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
    })
    outputDirectory.set(layout.buildDirectory.dir("generated/steamHelperAssets"))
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

val preparedGameAssets = providers.environmentVariable("PABOX_STEAM_GAME_ASSETS").orNull
val steamGame = tasks.register<PrepareSteamGame>("prepareSteamGame") {
    requiredFiles.set(gameFiles)
    val source = providers.gradleProperty("steamGameDir").orElse(providers.environmentVariable("PABOX_STEAM_GAME_DIR"))
    gameDirectory.set(layout.dir(source.map { rootProject.file(it) }))
    outputDirectory.set(layout.buildDirectory.dir("generated/steamGameAssets"))
}

val signingPropertiesPath = providers.environmentVariable("PABOX_SIGNING_PROPERTIES").orNull
val signingPropertiesFile = signingPropertiesPath?.let { rootProject.file(it) }
    ?: rootProject.file("signing/keystore.properties")
val signRelease = signingPropertiesFile.isFile
check(signingPropertiesPath == null || signRelease) { "PABOX_SIGNING_PROPERTIES must point to a file" }

val commitCount = providers.exec {
    workingDir(rootDir)
    commandLine("git", "rev-list", "--count", "HEAD")
}.standardOutput.asText.get().trim().toInt()

android {
    namespace = "com.youfeng.pabox"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.youfeng.pabox"
        minSdk = 30
        targetSdk = 37
        versionCode = commitCount
        versionName = "0.2.0"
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
            // Only ARM64 has a complete Linux runtime, Box64 and graphics stack.
            abiFilters += "arm64-v8a"
        }
    }

    packaging {
        jniLibs {
            // Standalone executables need a filesystem path after installation.
            useLegacyPackaging = true
            // The Husk loader carries its own appended executable segment.
            keepDebugSymbols += "**/libpabox_husk.so"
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
}

androidComponents.onVariants { variant ->
    checkNotNull(variant.buildConfigFields).put(
        "REQUIRED_GAME_FILES",
        BuildConfigField("String", "\"${gameFiles.joinToString(",")}\"", null)
    )
    val type = variant.buildType
    val suffix = if (type == "release" && !signRelease) "-unsigned" else ""
    variant.outputs.forEach { output ->
        output.outputFileName.set("PABox-$type$suffix.apk")
    }
    variant.sources.assets?.addGeneratedSourceDirectory(steamHelpers, BuildSteamHelpers::outputDirectory)
    if (preparedGameAssets == null) {
        variant.sources.assets?.addGeneratedSourceDirectory(steamGame, PrepareSteamGame::outputDirectory)
    } else {
        val assets = file(preparedGameAssets)
        check(assets.resolve("steam-game/index.properties").isFile &&
            assets.resolve("steam-game/game.tar.zst.part").isFile) { "Incomplete prebuilt game assets" }
        variant.sources.assets?.addStaticSourceDirectory(assets.absolutePath)
    }
}

dependencies {
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // Hilt 2.61's default metadata reader cannot parse Kotlin 2.5 classes.
    ksp(libs.kotlin.metadata)
    implementation(project(":gamepatch"))
    testImplementation(libs.junit)
    testRuntimeOnly(variantOf(libs.zstd) { artifactType("jar") })

    implementation(libs.appcompat)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.datastore.preferences)
    testImplementation(libs.coroutines.test)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.compose.preview)
    debugImplementation(libs.compose.tooling)
    debugImplementation(libs.compose.test.manifest)
    androidTestImplementation(composeBom)
    androidTestImplementation(libs.compose.test.junit)
    androidTestImplementation(libs.ext.junit)
    androidTestImplementation(libs.espresso.core)
    implementation(libs.material)
    implementation(libs.core.ktx)
    implementation(libs.compress)
    implementation(libs.sevenzip)
    implementation(libs.xz)
    implementation(libs.gson)
    implementation(libs.okio)
    implementation(libs.okhttp.client)
    implementation(libs.okhttp.dns)
    implementation(libs.bcprov)
    // The Android archive streams need the AAR variant with native zstd libraries.
    implementation(variantOf(libs.zstd) { artifactType("aar") })
}
