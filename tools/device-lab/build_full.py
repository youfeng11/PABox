"""Create a private diagnostic APK with an isolated application ID and optional native crash tracing."""
import os
from pathlib import Path
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "_device-lab"
WORK = OUT / "work" / "full"
PROP = "paboxLabOutput"
SCRIPT = "steam-desktop.sh"
LAUNCH_ENV = '    start_fex_server || return 1'
LAB_ENV = """    lab_mode=base
    if [ -r "$app_data/files/lab-mode" ]; then lab_mode=$(cat "$app_data/files/lab-mode"); fi
    case "$lab_mode" in
        trace) : > "$session/debug-mode" ;;
        base) ;;
        *) trace_launch "lab bad-mode"; return 9 ;;
    esac
    trace_launch "lab mode=$lab_mode"
""" + LAUNCH_ENV

# Generated only in the ignored lab folder. The production build files stay untouched.
INIT = """gradle.beforeProject { p ->
    if (p.path == ':app') {
        def out = new File(p.providers.gradleProperty('paboxLabOutput').get())
        p.layout.buildDirectory.set(new File(out, 'app'))
        p.pluginManager.withPlugin('com.android.application') {
            p.androidComponents.finalizeDsl { dsl ->
                dsl.buildTypes.getByName('debug').applicationIdSuffix = '.labgame'
                dsl.sourceSets.getByName('debug').assets.srcDir(new File(out, 'assets'))
            }
        }
    }
}
"""


def main():
    source = ROOT / "app/src/main/assets" / SCRIPT
    base = source.read_text("utf-8")
    if base.count(LAUNCH_ENV) != 1:
        raise SystemExit("Launcher changed. Review the debug overlay before building.")
    if not (os.getenv("PABOX_STEAM_GAME_ASSETS") or os.getenv("PABOX_STEAM_GAME_DIR")):
        raise SystemExit("Set PABOX_STEAM_GAME_ASSETS or PABOX_STEAM_GAME_DIR to the private local fixture.")
    overlay = WORK / "assets" / SCRIPT
    overlay.parent.mkdir(parents=True, exist_ok=True)
    overlay.write_text(base.replace(LAUNCH_ENV, LAB_ENV), encoding="utf-8", newline="\n")
    init = WORK / "lab.init.gradle"
    init.write_text(INIT, encoding="utf-8")
    subprocess.run([str(ROOT / "gradlew.bat"), "-I", str(init), f"-P{PROP}={WORK}",
                    ":app:assembleDebug", "--max-workers=3", "--offline", "--console=plain"],
                   cwd=ROOT, check=True)
    apk = WORK / "app/outputs/apk/debug/PABox-debug.apk"
    with zipfile.ZipFile(apk) as package:
        if package.read("assets/" + SCRIPT) != overlay.read_bytes():
            raise RuntimeError("Missing lab-only trace setting")
        package.getinfo("lib/arm64-v8a/libpabox_fexld.so")
        package.getinfo("assets/fex-runtime-v1.tar.zst")
        if not package.getinfo("assets/steam-game/game.tar.zst.part").file_size:
            raise RuntimeError("Game files missing")
        if "com.youfeng.pabox.labgame".encode("utf-16le") not in package.read("AndroidManifest.xml"):
            raise RuntimeError("Unexpected package ID")
    shutil.copyfile(apk, OUT / "PABox-GameLab.apk")
    print("Ready: PABox-GameLab.apk")


if __name__ == "__main__":
    main()
