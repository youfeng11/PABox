"""Stage a local-only FEX smoke test. No downloads, installation or changes to the release build."""
import argparse
from pathlib import Path
import shutil
import tarfile

HERE = Path(__file__).resolve().parent
APP = HERE.parents[2] / "app"
COMPONENTS = {
    "usr/local/bin/FEXServer": "FEXServer",
    "usr/local/share/fex-emu/GuestThunks/libGL-guest.so": "x64/libGL.so.1",
    "usr/local/lib/fex-emu/HostThunks/libGL-host.so": "thunks/libGL-host.so",
}


def stage(args):
    work = args.out.resolve()
    if work.is_relative_to(HERE.parents[2]):
        raise ValueError("Use a separate work directory outside PABox")
    script = (APP / "src/main/assets/steam-desktop.sh").read_text(encoding="utf-8")
    hook = "run_worker() {\n"
    if script.count(hook) != 1:
        raise ValueError("Unexpected PABox launch script")
    sources = {
        "FEX": args.fex,
        "launch.sh": HERE / "launch.sh",
        **{f"gnu/{name}": args.gnu / name for name in (
            "ld-linux-aarch64.so.1", "libc.so.6", "libm.so.6", "libdl.so.2",
            "libpthread.so.0", "libresolv.so.2", "librt.so.1")},
        **{f"host/{name}": args.host / name for name in (
            "libgcc_s.so.1", "libstdc++.so.6", "libxxhash.so.0")},
        **{f"x64/{name}": args.guest / name for name in ("libGLU.so.1", "libuuid.so.1")},
    }
    for name, path in sources.items():
        if not path.is_file():
            raise FileNotFoundError(path)
        if name.endswith(".sh"):
            continue
        with path.open("rb") as file:
            header = file.read(20)
        expected = 62 if name.startswith("x64/") else 183
        if header[:6] != b"\x7fELF\x02\x01" or int.from_bytes(header[18:20], "little") != expected:
            raise ValueError(f"Wrong ELF architecture: {path}")
    if work.exists() and any(work.iterdir()):
        raise FileExistsError("Use a new or empty work directory")
    payload = work / "fexlab"
    for name, path in sources.items():
        dest = payload / name
        dest.parent.mkdir(exist_ok=True, parents=True)
        shutil.copyfile(path, dest)
    remaining = COMPONENTS.copy()
    with tarfile.open(args.components, mode="r|zst") as archive:
        for entry in archive:
            key = entry.name.removeprefix("./")
            if key in remaining and entry.isfile():
                dest = payload / remaining.pop(key)
                dest.parent.mkdir(exist_ok=True, parents=True)
                with archive.extractfile(entry) as src, dest.open("wb") as target:
                    shutil.copyfileobj(src, target)
    if remaining:
        raise ValueError(f"Missing DroidDeck components: {list(remaining)}")
    libs = work / "jnilibs/arm64-v8a"
    libs.mkdir(parents=True)
    shutil.copyfile(sources["gnu/ld-linux-aarch64.so.1"], libs / "libpabox_fexld.so")
    assets = work / "assets"
    assets.mkdir()
    script = script.replace(hook, hook + '''    if [ -f "$app_data/cache/fexlab/launch.sh" ]; then
        . "$app_data/cache/fexlab/launch.sh"
        fexlab_launch
        return $?
    fi
''')
    (assets / "steam-desktop.sh").write_text(script, encoding="utf-8", newline="\n")
    print(f"Prepared {work}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ("out", "fex", "components", "gnu", "host", "guest"):
        parser.add_argument("--" + arg, required=True, type=Path)
    stage(parser.parse_args())
