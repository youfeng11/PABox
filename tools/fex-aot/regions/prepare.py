"""Stage the local-only game launcher for the independent debug APK."""
import argparse
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
HOOK = '    fex="$runtime/fex-runtime-v1"'
LAUNCH = '"$preloads" "$fex/FEX"'
SELECT = '''    engine="$fex/FEX"
    variant=$(cat "$app_data/cache/variant" 2>/dev/null || true)
    [ "$launch_mode" != steam ] || variant=C
    case "$variant" in
      F|I)
        engine="$app_data/cache/jit"
        export PABOX_LAB_IR=7
        [ "$variant" != I ] || export PABOX_LAB_IR=0
        [ ! -f "$app_data/cache/trace" ] || export PABOX_LAB_REPORT=1
        ;;
      *) variant=C ;;
    esac
    trace_launch "measurement=$variant"'''


def stage(out):
    if out.resolve().is_relative_to(REPO):
        raise ValueError('Use a separate lab directory outside the repository')
    src = REPO / 'app/src/main/assets/steam-desktop.sh'
    text = src.read_text(encoding='utf-8')
    if text.count(HOOK) != 1 or text.count(LAUNCH) != 1:
        raise ValueError('Unexpected runtime selection or launch command')
    script = text.replace(HOOK, HOOK + '\n' + SELECT).replace(LAUNCH, '"$preloads" "$engine"')
    assets = out / 'assets'
    assets.mkdir(parents=True, exist_ok=True)
    (assets / src.name).write_text(script, encoding='utf-8', newline='\n')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('out', type=Path)
    stage(parser.parse_args().out)
