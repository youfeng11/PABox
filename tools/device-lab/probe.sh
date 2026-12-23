#!/system/bin/sh
set -eu
mode=$1
root=$2
native=$3
variant=$4
backend=local
runtime=$root/runtime
worker=$root/worker
session=$runtime/session
screen_width=1300
screen_height=585
x11=$runtime/x11-test
home=$root/home
ldr=$native/libpabox_husk.so
husk=$runtime/husk-0.0.46
linux_libs=$runtime
mkdir -p "$session"/.X11-unix "$session"/shm "$session"/framebuffer "$home"/run "$root/shader"
export HOME="$home" PATH=/system/bin LANG=C LC_ALL=C TMPDIR="$session" STEAM_TMP="$session"
export PRIDROID_STEAM_SHM_DIR="$session/shm"
export XDG_RUNTIME_DIR="$home/run" XLOCALEDIR="$x11/usr/share/X11/locale"
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LIBGL_KOPPER_DISABLE=true
mkdir -p "$runtime/usr/bin" "$runtime/usr/share/X11" "$runtime/var/lib/xkb" "$runtime/run/husk/ipc" "$runtime/dev"
[ -L "$runtime/tmp" ] || ln -s session "$runtime/tmp"
[ -L "$runtime/dev/shm" ] || ln -s ../session/shm "$runtime/dev/shm"
# @HUSK@

if [ "$mode" = runtime ]; then
    (cd "$runtime"; husk_env "$husk_libs"
        exec "$ldr" --library-path "$husk_libs" bin/sh -c 'test -d /tmp/shm && printf "LAB_HUSK_OK\n"')
    exit $?
fi

if [ "$mode" = x11 ]; then
    x_pid=
    ln -sf ../../x11-test/usr/bin/xkbcomp "$runtime/usr/bin/xkbcomp"
    ln -sf ../../../x11-test/usr/share/X11/xkb "$runtime/usr/share/X11/xkb"
    cleanup() {
        trap '' INT TERM HUP
        [ -z "$x_pid" ] || kill "$x_pid" 2>/dev/null || :
        wait "$x_pid" 2>/dev/null || :
    }
    trap cleanup EXIT
    trap 'exit 124' INT TERM HUP
    : > "$session/x-display.pending"
    : > "$session/x-server.pid"
    : > "$session/startup.log"
# @X11@
    printf 'LAB_X11_OK display=%s\n' "$DISPLAY"
    exit 0
fi

[ "$mode" = worker ] || exit 64
unset LD_PRELOAD LD_LIBRARY_PATH
export MG_DIR_PATH="$root/shader" MG_ANGLE_DIR= PABOX_RENDERER=mobileglues MOBILEGL_BACKEND_TYPE=DirectGLES
export SFPEW_EGL="$native/libmobileglues.so" PABOX_SFPEW="$native/libSimpleFPEWrapper.so"
printf '{"enableANGLE":2}\n' > "$root/shader/config.json"
fex="$root/fex"
fex_pid=
fex_launch=0
trace_launch() { echo "LAB $*"; }
# @FEX@
trap stop_fex_server EXIT
trap 'exit 124' INT TERM HUP
export PABOX_GAME=1 PABOX_STEAM_FUTEX=local FEX_ROOTFS="$session/fex-root"
export FEX_APP_CONFIG_LOCATION="$session/config/" FEX_APP_DATA_LOCATION="$session/data/"
export FEX_APP_CACHE_LOCATION="$session/cache/" FEX_OUTPUTLOG=stderr FEX_SILENTLOG=0
export FEX_THUNKHOSTLIBS="$fex/thunks"
mkdir -p "$FEX_ROOTFS/lib64" "$FEX_ROOTFS/etc" "$session/gl" "$session/config" "$session/data" "$session/cache"
cp "$root/guest/ld-linux-x86-64.so.2" "$FEX_ROOTFS/lib64/"
chmod 700 "$FEX_ROOTFS/lib64/ld-linux-x86-64.so.2"
for name in libGL.so.1 libGLX.so.0 libOpenGL.so.0; do
    ln -sf "$worker/libpridroid_worker_egl.so" "$session/gl/$name"
done
ln -sf libGL.so.1 "$fex/x64/libOpenGL.so.0"
: > "$FEX_ROOTFS/etc/ld.so.preload"
export FEX_ENV="LD_LIBRARY_PATH=$fex/x64:$root/guest"
libs="$session/gl:$fex/host:$worker:$linux_libs"
start_fex_server
case "$variant" in
    loader*)
        # Ask the guest loader for dependencies without entering the game.
        cd "$root/game"
        preload="$root/game/game-touch-state.so"
        case "$variant" in
            loader-cwd) cd "$root/game/lib64" ;;
            loader-preload) preload="$preload:$root/game/lib64/libsndio.so.6.1" ;;
            loader-notouch) preload= ;;
        esac
        printf '%s\n' "$preload" > "$FEX_ROOTFS/etc/ld.so.preload"
        export FEX_ENV="LD_LIBRARY_PATH=$fex/x64:$root/game/lib64:$root/guest:$root/compat"
        set -- "$native/libpabox_fexld.so" --library-path "$fex/gnu:$libs" \
            "$fex/FEX" "$FEX_ROOTFS/lib64/ld-linux-x86-64.so.2"
        if [ "$variant" = loader-trace ]; then
            "$@" --verify "$root/game/PrisonArchitect.x86_64"
            echo LAB_VERIFY_OK
        fi
        "$@" --list "$root/game/PrisonArchitect.x86_64" > "$session/deps" 2>&1 || { cat "$session/deps"; exit 65; }
        cat "$session/deps"
        grep -q 'libsteam_api.so => /' "$session/deps" || exit 65
        if grep -qE 'not found|cannot be preloaded' "$session/deps"; then exit 65; fi
        echo LAB_DEPENDENCIES_OK
        ;;
    base)
        cd "$root/guest"
        "$native/libpridroid_worker_egl_host.so" --game "$worker/ld-linux-aarch64.so.1" \
            "$libs" "$worker/libpridroid_worker_egl.so:$native/libpridroid_steam_posix_shm.so" \
            "$fex/FEX" "$root/guest/diagnosis.x86_64" "$root/gpu.sock"
        ;;
    *) exit 64 ;;
esac
