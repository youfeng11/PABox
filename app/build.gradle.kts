import com.android.build.gradle.api.ApkVariantOutput
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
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
