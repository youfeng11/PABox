#!/system/bin/sh
# Run only inside com.youfeng.pabox.lab. Steam programs are inspected with
# --list. Do not launch the Steam client, log in, or use a game installation.
set -u
cd "$2" || exit 1
root=$2
native=$3
export HOME="$root/home" TMPDIR="$root/tmp" PATH=/system/bin LC_ALL=C
mkdir -p home tmp tmp/.X11-unix run/husk/ipc/shm run/husk/ipc/sem run/husk/ipc/msg dev/shm
export GLIBC_TUNABLES=glibc.pthread.rseq=0
export BOX64_NOBANNER=1 BOX64_LOG=1 BOX64_DYNACACHE=0 BOX64_DYNAREC=1
unset LD_PRELOAD LD_LIBRARY_PATH
test_case() {
    label=$1
    shift
    echo "BEGIN $label"
    timeout -k 1 7 "$@"
    echo "END $label $?"
}
export BOX64_LD_LIBRARY_PATH="$root/guest"
test_case compat-control "$native/liblabcompat.so" --library-path "$root/compat:$root/lib" bin/husk-test control
test_case worker-control "$native/liblabworker.so" --library-path "$root/worker:$root/lib" bin/husk-test control
PABOX_STEAM_ROOT="$root" test_case game-semaphore-pid "$native/liblabworker.so" --library-path "$root/worker:$root/lib" --preload "$native/liblabgameipc.so" bin/husk-test semaphore-pid
test_case worker-box64 "$native/liblabworker.so" --library-path "$root/worker:$root/lib" bin/box64 "$root/guest/diagnosis.x86_64"
test_case steam-control "$native/liblabcompat.so" --library-path "$root/compat:$root/steam:$root/lib" --list steam/steam
export NR_ROOTFS="$root" NR_LD="$native/liblabhusk.so" NR_SIGSYS=enosys NR_PERF_CACHE=0
export NR_SIGSYS_LOG="$root/tmp/sigsys.log"
export NR_LIBRARY_PATH="$root/husk:$root/lib"
libs_to_check="husk noble"
if [ "$4" = husk-mixed ]; then libs_to_check="husk lib compat worker noble"; fi
for libs in $libs_to_check; do
    if [ -f "$libs/libc.so.6" ] || [ -f "$libs/libm.so.6" ]; then
        export NR_LIBRARY_PATH="$root/$libs:$root/husk:$root/lib"
        test_case "libc-$libs" "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/husk-test control
    fi
done
export NR_LIBRARY_PATH="$root/husk:$root/noble:$root/lib"
NR_LD="$native/liblabpabox.so" test_case pabox-semaphore-pid "$native/liblabpabox.so" --library-path "$NR_LIBRARY_PATH" bin/husk-test semaphore-pid
# Exercise the same IPC files across the desktop and game libc processes.
cross_ipc() {
    desktop="$native/liblabpabox.so"
    game="$native/liblabworker.so"
    dl="$root/husk:$root/noble:$root/lib"
    gl="$root/worker:$root/lib"
    if [ "$1" = desktop-game ]; then
        "$desktop" --library-path "$dl" bin/husk-test cross-create &&
        PABOX_STEAM_ROOT="$root" "$game" --library-path "$gl" --preload "$native/liblabgameipc.so" bin/husk-test cross-consume &&
        "$desktop" --library-path "$dl" bin/husk-test cross-verify
    else
        PABOX_STEAM_ROOT="$root" "$game" --library-path "$gl" --preload "$native/liblabgameipc.so" bin/husk-test cross-create &&
        "$desktop" --library-path "$dl" bin/husk-test cross-consume &&
        PABOX_STEAM_ROOT="$root" "$game" --library-path "$gl" --preload "$native/liblabgameipc.so" bin/husk-test cross-verify
    fi
}
for direction in desktop-game game-desktop; do
    echo "BEGIN cross-$direction"
    cross_ipc "$direction"
    echo "END cross-$direction $?"
done

test_case paths "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/husk-test
NR_PERF_CACHE=7 test_case paths-warm "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/husk-test
test_case xkb "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/xkbcomp -version
# Exercise the real server and its xkbcomp child. Only the test root gets a socket.
mkdir -p tmp/.X11-unix tmp/.Xkb-lock var/lib/xkb
export XLOCALEDIR=/usr/share/X11/locale
echo "BEGIN xvfb"
"$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/Xvfb -displayfd 1 -screen 0 800x450x24 \
    -nolisten tcp -extension MIT-SHM -fp /usr/share/fonts/X11/misc > "$root/x-display" &
server=$!
stop_x() {
    kill "$server" 2>/dev/null || :
    wait "$server" 2>/dev/null || :
}
trap stop_x EXIT
rc=1
for count in $(seq 1 80); do
    if [ -s "$root/x-display" ]; then
        number=$(head -1 "$root/x-display")
        case "$number" in ''|*[!0-9]*) break ;; esac
        export DISPLAY=:$number
        timeout -k 1 6 "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/husk-test display
        rc=$?
        break
    fi
    kill -0 "$server" 2>/dev/null || break
    sleep 0.1
done
stop_x
trap - EXIT
echo "END xvfb $rc"
test_case box64 "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/box64 "$root/guest/diagnosis.x86_64"
export BOX64_LD_LIBRARY_PATH=/guest
test_case box64-guest "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/box64 /guest/diagnosis.x86_64
PABOX_STEAM_FUTEX=steam test_case box64-futex "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/box64 /guest/futex.x86_64
export NR_LIBRARY_PATH="$root/husk:$root/noble:$root/steam:$root/lib"
for elf in steam/steam steam/steamclient.so steam/steamwebhelper worker/libpridroid_worker_egl.so; do
    test_case "list-${elf##*/}" "$NR_LD" --library-path "$NR_LIBRARY_PATH" --list "$elf"
done
for lib in libX11.so.6 libMobileGL.so libGL.so.1 steamclient.so libcef.so; do
    test_case "load-$lib" "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/husk-test load "$lib"
done
LD_BIND_NOW=1 test_case cef-linked "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/web-test control
GLIBC_TUNABLES=glibc.pthread.rseq=0:glibc.rtld.optional_static_tls=8192 test_case cef-reserved "$NR_LD" --library-path "$NR_LIBRARY_PATH" bin/husk-test load libcef.so
preload=
for lib in libpabox_husk_steam.so libpridroid_steam_peer_lsof_direct.so; do
    test_case "load-$lib" "$native/liblabpabox.so" --library-path "$NR_LIBRARY_PATH" bin/husk-test load "$root/compat/$lib"
    preload="${preload:+$preload:}$root/compat/$lib"
done
export NR_LD="$native/liblabpabox.so" PABOX_STEAM_FUTEX=steam
test_case preload "$NR_LD" --library-path "$NR_LIBRARY_PATH" --preload "$preload" bin/husk-test
LD_BIND_NOW=1 test_case cef-preloaded "$NR_LD" --library-path "$NR_LIBRARY_PATH" --preload "$preload" bin/web-test control
echo "END matrix"
