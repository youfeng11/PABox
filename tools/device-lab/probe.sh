#!/system/bin/sh
set -eu
mode=$1
root=$2
native=$3
variant=$4
dynarec=1
level=1
case "$variant" in
    *interpreter) dynarec=0; level=2 ;;
    *trace) level=2 ;;
esac
runtime=$root/runtime
worker=$root/worker
session=$root/session
screen_width=1300
screen_height=585
x11=$runtime/x11-test
home=$root/home
proot=$native/libpridroid_steam_proot.so
linux_libs=$runtime
mkdir -p "$session"/.X11-unix "$session"/shm "$session"/framebuffer "$home"/run "$root/shader"
export HOME="$home" PATH=/system/bin LANG=C LC_ALL=C TMPDIR="$session" STEAM_TMP="$session"
export STEAM_ARM64_TMP_ROOT="$session" STEAM_ARM64_SHM_ROOT="$session/shm" PRIDROID_STEAM_SHM_DIR="$session/shm"
export XDG_RUNTIME_DIR="$home/run" XLOCALEDIR="$x11/usr/share/X11/locale"
export PROOT_TMP_DIR="$session" PROOT_LOADER="$native/libpridroid_steam_proot_loader.so"
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LIBGL_KOPPER_DISABLE=true
# @PROOT@

if [ "$mode" = proot ]; then
    run_proot --sysvipc --link2symlink --kill-on-exit -r / -w "$session" -b "$session:/tmp" \
        /system/bin/env -u LD_PRELOAD /system/bin/sh -c 'printf "LAB_PROOT_OK\n"'
fi

if [ "$mode" = x11 ]; then
    x_pid=
    x_server=
    # @READ_SERVER@
    cleanup() {
        trap '' INT TERM HUP
        read_x_server
        [ -z "$x_server" ] || kill "$x_server" 2>/dev/null || :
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
export BOX64_LOG=$level BOX64_SHOWSEGV=1 BOX64_SHOWBT=1 BOX64_DYNACACHE=0 BOX64_DYNAREC="$dynarec"
export BOX64_DYNAREC_CALLRET=0 BOX64_LD_LIBRARY_PATH="$root/guest" BOX64_NOBANNER=1
export BOX64_LIBGL="$worker/libpridroid_worker_egl.so"
export MG_DIR_PATH="$root/shader" MG_ANGLE_DIR= PABOX_RENDERER=mobileglues MOBILEGL_BACKEND_TYPE=DirectGLES
export SFPEW_EGL="$native/libmobileglues.so" PABOX_SFPEW="$native/libSimpleFPEWrapper.so"
printf '{"enableANGLE":2}\n' > "$root/shader/config.json"
binary="$root/guest/diagnosis.x86_64"
translator="$native/libpabox_box64.so"
case "$variant" in
    loader*)
        binary="$root/game/PrisonArchitect.x86_64"
        translator="$native/libpabox_box64_loader.so"
        [ -f "$translator" ] && [ -f "$binary" ] || exit 65
        export BOX64_LD_PRELOAD="$root/game/game-touch-state.so"
        export BOX64_LD_LIBRARY_PATH="$root/game/lib64:$root/compat"
        export BOX64_EMULATED_LIBS=libSDL2-2.0.so.0
        export SDL_AUDIODRIVER=alsa SDL_VIDEODRIVER=x11 SDL_VIDEO_GL_DRIVER=libGL.so.1
        cd "$root/game"
        case "$variant" in
            loader-direct) export LAB_NO_SNDIO_RUNPATH=1 ;;
            loader-cwd) cd "$root/game/lib64" ;;
            loader-preload) export BOX64_LD_PRELOAD="$BOX64_LD_PRELOAD:$root/game/lib64/libsndio.so.6.1" ;;
            loader-notouch) unset BOX64_LD_PRELOAD ;;
        esac
        ;;
    *) cd "$root/guest" ;;
esac
exec "$native/libpridroid_worker_egl_host.so" --game "$worker/ld-linux-aarch64.so.1" \
    "$worker:$linux_libs" "$worker/libpridroid_worker_egl.so:$native/libpridroid_steam_posix_shm.so" \
    "$translator" "$binary" "$root/gpu.sock"
