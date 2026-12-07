package com.youfeng.pabox

object C {
    object deps {
        const val ROOT = "dependencies"
        // The Linux libraries are identical to the Linux entries in revision 12.
        const val BUNDLE_VERSION = 12
    }

    object assets {
        const val BUNDLES_LIBS = "bundles/libs.tar.xz"
    }

    object shprefs {
        const val NAME = "com.youfeng.pabox.PREFS"

        object keys {
            const val ARE_DEPENDENCIES_INSTALLED = "areDependenciesInstalled"
            const val DEPENDENCIES_BUNDLE_VERSION = "dependenciesBundleVersion"
        }
    }

    object files {
        const val GAME_BIN = "PrisonArchitect.x86_64"
    }
}
