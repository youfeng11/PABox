import org.gradle.process.ExecOperations
import java.util.Locale
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.youfeng.pabox.gamepatch"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = 30
        ndk {
            // The standalone touch bridge uses the same 64-bit wire layout on both Android ABIs.
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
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
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

abstract class BuildLinuxGameTouch : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:Input
    abstract val ndkVersion: Property<String>

    @get:Input
    abstract val hostToolchain: Property<String>

    @get:Internal
    abstract val ndkDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    protected abstract val execOperations: ExecOperations

    @TaskAction
    fun compile() {
        val host = hostToolchain.get()
        val clang = if (host.startsWith("windows")) "clang.exe" else "clang"
        val toolchain = ndkDirectory.dir("toolchains/llvm/prebuilt/$host").get()
        val sources = sourceDirectory.get()
        val output = outputDirectory.file("game-touch-state-x86_64.so").get().asFile
        output.parentFile.mkdirs()

        val roomObject = temporaryDir.resolve("room-menu.o")
        val objcopy = if (host.startsWith("windows")) "llvm-objcopy.exe" else "llvm-objcopy"
        execOperations.exec {
            executable(toolchain.file("bin/$clang").asFile)
            args("--target=x86_64-linux-gnu", "-c", sources.file("linux/room_menu.S").asFile, "-o", roomObject)
        }
        execOperations.exec {
            executable(toolchain.file("bin/$objcopy").asFile)
            args("-O", "binary", "--only-section=.text", roomObject, output.resolveSibling("room-menu.bin"))
        }

        execOperations.exec {
            executable(toolchain.file("bin/$clang").asFile)
            args(
                "--target=x86_64-linux-gnu", "-fuse-ld=lld", "-std=c11",
                "-shared", "-nostdlib", "-ffreestanding", "-fPIC", "-O2", "-fvisibility=hidden",
                "-Wall", "-Wextra", "-Werror", "-Wl,-soname,game-touch-state.so",
                "-I", sources.dir("shared").asFile, "-o", output,
                sources.file("linux/game_touch_state.c").asFile,
                sources.file("linux/game_placement.c").asFile,
                sources.file("linux/game_room_menu.c").asFile,
                sources.file("linux/game_escape.c").asFile,
            )
        }
    }
}

val hostOs = providers.systemProperty("os.name").map { it.lowercase(Locale.ROOT) }
val linuxGameTouch = tasks.register<BuildLinuxGameTouch>("buildLinuxGameTouch") {
    sourceDirectory.set(layout.projectDirectory.dir("src/main/cpp"))
    ndkDirectory.set(androidComponents.sdkComponents.ndkDirectory)
    ndkVersion.set(libs.versions.ndk.get())
    hostToolchain.set(hostOs.map { os ->
        when {
            os.startsWith("windows") -> "windows-x86_64"
            os.startsWith("mac") -> "darwin-x86_64"
            else -> "linux-x86_64"
        }
    })
    outputDirectory.set(layout.buildDirectory.dir("generated/gamepatchAssets"))
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(linuxGameTouch, BuildLinuxGameTouch::outputDirectory)
}

dependencies {
    testImplementation(libs.junit)
}
