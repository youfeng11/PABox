#!/system/bin/sh
set -eu

runtime=$1
native=$2
app_data=$3
session=$4
game=$5
app_alias=$6
screen_width=${7:-1280}
screen_height=${8:-720}
ui_scale=${9:-1.000000}
worker=${10:-}
backend=${11:-steam}

home=$runtime/profile
steam="$home/Steam"
client=$steam/steamrtarm64
compat=$runtime/native-compat
x11=$runtime/x11-test
root=$runtime/resolver-root
proot=$native/libpridroid_steam_proot.so
ldr=$compat/ld-linux-aarch64.so.1
broker=$session/ipc.sock
pipe="$home/.steam/steam.pipe"
helper=$client/steamwebhelper.sh
original=$client/steamwebhelper.sh.pridroid-original

mkdir -p "$session/.X11-unix" "$session/shm" "$session/framebuffer" "$home/run" "$home/fc-cache" \
    "$root$native" "$root$app_data" "$root$app_alias" "$root/etc" "$root/bin" "$root/linkerconfig" \
    "$root/vendor" "$root/odm" "$root/product" "$root/system_ext" \
    "$root/sys" "$root/tmp" "$root/dev/shm" "$root/data/data/com.termux/files/usr/glibc/etc" \
    "$root/data/data/com.termux/files/usr/tmp"
chmod 700 "$session" "$session/shm" "$home/run"

termux_etc=$root/data/data/com.termux/files/usr/glibc/etc
cp "$session/resolv.conf" "$termux_etc/resolv.conf"
cp "$session/resolv.conf" "$root/etc/resolv.conf"
cp /system/etc/hosts "$termux_etc/hosts"
cp /system/etc/hosts "$root/etc/hosts"
printf 'hosts: files dns\n' > "$termux_etc/nsswitch.conf"
printf 'hosts: files dns\n' > "$root/etc/nsswitch.conf"

# Recover an interrupted session from older builds. New sessions leave the client intact.
if [ -f "$original" ]; then
    mv -f "$original" "$helper"
fi

x_pid=
x_server=
steam_pid=
steam_main=
broker_pid=
client_gpu_pid=
game_pid=
game_has_run=0
send_steam_command() {
    timeout -s KILL 2 /system/bin/sh -c 'printf "steam %s\n" "$2" > "$1"' sh "$pipe" "$1"
}

steam_webhelpers() {
    for pid in $(pgrep -f "$client/steamwebhelper" 2>/dev/null || true); do
        if tr '\000' '\n' 2>/dev/null < "/proc/$pid/environ" | grep -Fxq "STEAM_TMP=$session"; then
            printf '%s\n' "$pid"
        fi
    done
}

stop_steam_webhelpers() {
    helpers=$(steam_webhelpers)
    [ -n "$helpers" ] || return 0
    for pid in $helpers; do kill "$pid" 2>/dev/null || true; done
    sleep 0.25
    for pid in $(steam_webhelpers); do kill -KILL "$pid" 2>/dev/null || true; done
}

stop_steam() {
    [ -n "$steam_pid" ] || return 0
    if [ -n "$steam_main" ] && kill -0 "$steam_main" 2>/dev/null && [ -p "$pipe" ]; then
        # Android normally writes directly to the pipe before signalling this script.
        if [ -f "$session/steam-shutdown-sent" ] ||
                send_steam_command '-shutdown' || send_steam_command 'steam://exit'; then
            seconds=10
            if [ "$game_has_run" -eq 1 ]; then
                printf 'shutdown\n' > "$session/state"
                # Steam may still be syncing this game's cloud saves.
                seconds=45
            fi
            shutdown_deadline=$(( $(/system/bin/date +%s) + seconds ))
            while kill -0 "$steam_pid" 2>/dev/null &&
                    [ "$(/system/bin/date +%s)" -lt "$shutdown_deadline" ]; do
                sleep 0.25
            done
        fi
    fi
    if ! kill -0 "$steam_pid" 2>/dev/null && wait "$steam_pid" 2>/dev/null; then
        printf 'Steam exited normally\n' > "$session/steam-shutdown.log"
        return 0
    fi
    [ -z "$steam_main" ] || kill "$steam_main" 2>/dev/null || true
    kill "$steam_pid" 2>/dev/null || true
    checks=0
    while kill -0 "$steam_pid" 2>/dev/null && [ "$checks" -lt 4 ]; do
        sleep 0.25
        checks=$((checks + 1))
    done
    [ -z "$steam_main" ] || kill -KILL "$steam_main" 2>/dev/null || true
    kill -KILL "$steam_pid" 2>/dev/null || true
    wait "$steam_pid" 2>/dev/null || true
    printf 'Steam stopped by runtime cleanup\n' > "$session/steam-shutdown.log"
}

read_x_server() {
    if [ -r "$session/x-server.pid" ]; then
        x_server=$(tr -d '[:space:]' < "$session/x-server.pid")
        case "$x_server" in ""|*[!0-9]*|0|1) x_server=;; esac
    fi
}

cleanup() {
    trap '' INT TERM HUP
    [ -z "$game_pid" ] || kill "$game_pid" 2>/dev/null || true
    stop_steam
    [ -z "$broker_pid" ] || kill "$broker_pid" 2>/dev/null || true
    if [ "$backend" = steam ]; then stop_steam_webhelpers; fi
    if [ -f "$session/workshop-trusted" ]; then
        if workshop_certutil -D -d "sql:$home/.pki/nssdb" -n 'PABox Workshop' >/dev/null 2>&1; then
            rm -f "$session/workshop-trusted"
        fi
    fi
    read_x_server
    [ -z "$x_server" ] || kill "$x_server" 2>/dev/null || true
    [ -z "$x_pid" ] || kill "$x_pid" 2>/dev/null || true
    if [ -n "$x_pid" ]; then
        wait "$x_pid" 2>/dev/null || true
    fi
    if [ -n "$client_gpu_pid" ]; then
        kill "$client_gpu_pid" 2>/dev/null || true
        wait "$client_gpu_pid" 2>/dev/null || true
    fi
}

trap cleanup EXIT
trap 'exit 130' INT TERM HUP

linux_libs=$runtime:$x11/lib:$runtime/ui-libs/lib:$runtime/media-libs/lib:$runtime/software-gl/lib:$runtime/shell-tools/lib:$runtime/desktop-utils/lib
export HOME="$home" PATH="$runtime/desktop-utils/usr/bin:/system/bin"
export XDG_CONFIG_HOME="$home/config" XDG_DATA_HOME="$home/data" XDG_RUNTIME_DIR="$home/run"
export TMPDIR="$session" STEAM_TMP="$session" STEAM_ARM64_TMP_ROOT="$session"
export STEAM_ARM64_SHM_ROOT="$session/shm" PRIDROID_STEAM_SHM_DIR="$session/shm"
export LIBGL_ALWAYS_SOFTWARE=1 GALLIUM_DRIVER=llvmpipe LIBGL_KOPPER_DISABLE=true
export LIBGL_DRIVERS_PATH="$runtime/software-gl/lib/dri" FONTCONFIG_FILE="$session/fonts.conf"
export SSL_CERT_FILE="$runtime/ca-certificates.crt"
unset LC_ALL
export LANG="${LANG:-en_US.UTF-8}" LANGUAGE="${LANGUAGE:-en_US:en}"
export LOCPATH="$runtime/device-locales-v1:$compat/locale"
# Keep decimal points in Linux game preferences while localizing messages and dates.
export LC_NUMERIC=C
export XLOCALEDIR="$x11/usr/share/X11/locale"
export PROOT_TMP_DIR="$session" PROOT_LOADER="$native/libpridroid_steam_proot_loader.so"
export TGCOMPAT_ROBUST_LIST=1 TGCOMPAT_SOCKET="$broker" TGCOMPAT_LD_SO="$ldr"
export PRIDROID_STEAM_LSOF="$native/libpridroid_steam_lsof.so"
export TGCOMPAT_LIBRARY_PATH="$compat:$client:$client/libs:$linux_libs"
export TGCOMPAT_EXEC_LD_PRELOAD="$native/libpridroid_steam_peer_lsof_direct.so:$native/libpridroid_steam_posix_shm.so:$compat/libtgcompat-robust.so:$compat/steam-legacy-tmp-shim.so:$compat/steam-unix-socket-shim.so:$compat/steam-cert-shim.so:$compat/steam-open-shim.so:$compat/libtgcompat-exec.so:$compat/steam-proc-self-shim.so"

run_proot() {
    export LD_LIBRARY_PATH="$native:$linux_libs"
    export LD_PRELOAD="$native/libpridroid_steam_talloc.so"
    exec "$proot" "$@"
}

# Only Steam and its children use the Linux frontend and the private Android server.
start_client_gpu() {
    [ -f "$PABOX_CLIENT_GPU_LIBRARY/libMobileGL.so" ] || return 1
    rm -f "$session/desktop-gpu.sock"
    (
        unset LD_PRELOAD MOBILEGL_TRANSPORT MOBILEGL_IPC_CONTROL
        export LD_LIBRARY_PATH="$native" MOBILEGL_IPC_DIAL=no MOBILEGL_BACKEND_TYPE=DirectGLES
        exec "$native/libMobileGLServer.so" "$session/desktop-gpu.sock" --serve --max-sessions 12
    ) > "$session/desktop-gpu.log" 2>&1 &
    client_gpu_pid=$!
    checks=0
    until [ -S "$session/desktop-gpu.sock" ]; do
        [ "$checks" -lt 100 ] && kill -0 "$client_gpu_pid" 2>/dev/null || return 1
        checks=$((checks + 1))
        sleep .02
    done
}

run_desktop() {
    if [ "$backend" = steam ]; then
        unset LIBGL_ALWAYS_SOFTWARE GALLIUM_DRIVER LIBGL_DRIVERS_PATH LIBGL_KOPPER_DISABLE
        export PABOX_WEB_LAUNCH="$native/libpabox_web_launch.so"
        export PABOX_WEB_HOST="$native/libpabox_web_host.so"
        export PABOX_WEB_GL_PATH="$session/web-gl:$TGCOMPAT_LIBRARY_PATH"
        export PABOX_WEB_GL_PRELOAD="$session/web-gl/libGL.so.1:$TGCOMPAT_EXEC_LD_PRELOAD"
        export TGCOMPAT_LIBRARY_PATH="$desktop_libs"
        export MOBILEGL_TRANSPORT=spawn MOBILEGL_IPC_CONTROL="unix:$session/desktop-gpu.sock"
        export MOBILEGL_IPC_DATA=shm MOBILEGL_IPC_SURFACE=offscreen MOBILEGL_BACKEND_TYPE=DirectGLES
        export MOBILEGL_GLX_PRESENT=putimage
    fi
    run_proot "$@"
}


workshop_certutil() (
    run_proot --link2symlink --kill-on-exit -r / -w "$session" \
        -b "$session:/tmp" -b "$runtime/ld-linux-aarch64.so.1:/lib/ld-linux-aarch64.so.1" \
        /system/bin/env -u LD_PRELOAD "$runtime/ld-linux-aarch64.so.1" \
        --library-path "$linux_libs" "$native/libpabox_workshop_certutil.so" "$@"
)

prepare_workshop_trust() {
    nss="$home/.pki/nssdb"
    mkdir -p "$nss" || return 1
    if [ ! -s "$nss/cert9.db" ]; then
        workshop_certutil -N --empty-password -d "sql:$nss" || return 1
    fi
    workshop_certutil -D -d "sql:$nss" -n 'PABox Workshop' >/dev/null 2>&1 || true
    workshop_certutil -A -d "sql:$nss" -n 'PABox Workshop' -t C,, -i "$session/workshop-ca.der" || return 1
    : > "$session/workshop-trusted"
}

export PRIDROID_X11_RUNTIME="$runtime" PRIDROID_X11_LIBRARIES="$linux_libs"
cat > "$session/xkbcomp" <<'XKB'
#!/system/bin/sh
exec "$PRIDROID_X11_RUNTIME/ld-linux-aarch64.so.1" \
    --library-path "$PRIDROID_X11_LIBRARIES" "$PRIDROID_X11_RUNTIME/x11-test/usr/bin/xkbcomp" \
    "$@" 2>> "$STEAM_TMP/xkb.log"
XKB
chmod 700 "$session/xkbcomp"
# Let Xvfb bind a free display before publishing it to Steam and Android.
# -displayfd skips the X lock file, so capture the server PID before exec.
run_proot --sysvipc --link2symlink --kill-on-exit -r / -w "$session" -b "$session:/tmp" \
    -b "$runtime/ld-linux-aarch64.so.1:/lib/ld-linux-aarch64.so.1" \
    -b "$x11/usr/share/X11/xkb:/usr/share/X11/xkb" -b "$session/xkbcomp:/usr/bin/xkbcomp" \
    /system/bin/env -u LD_PRELOAD /system/bin/sh -c '
        echo "$$" > "$STEAM_TMP/x-server.pid" || exit 21
        exec "$@"
    ' sh "$runtime/ld-linux-aarch64.so.1" \
    --library-path "$linux_libs" --preload "$native/libpridroid_steam_xvfb_ids.so" \
    "$x11/usr/bin/Xvfb" -displayfd 1 \
    -screen 0 "${screen_width}x${screen_height}x24" -fbdir "$session/framebuffer" -nolisten tcp -extension MIT-SHM \
    -fp "$x11/usr/share/fonts/X11/misc" > "$session/x-display.pending" 2> "$session/x.log" &
x_pid=$!
checks=0
while :; do
    if [ -s "$session/x-display.pending" ] && IFS= read -r number < "$session/x-display.pending"; then
        case "$number" in ""|*[!0-9]*) exit 21 ;; esac
        if [ -S "$session/.X11-unix/X$number" ]; then break; fi
    fi
    if [ "$checks" -ge 60 ] || ! kill -0 "$x_pid" 2>/dev/null; then
        echo 'failure=x11-start' >> "$session/startup.log" || :
        exit 21
    fi
    checks=$((checks + 1))
    sleep 0.25
done
read_x_server
export DISPLAY=":$number"
echo "stage=x11-ready display=$DISPLAY" >> "$session/startup.log" || :
mv "$session/x-display.pending" "$session/x-display"

if [ "$backend" = steam ]; then
    start_client_gpu || exit 21
    desktop_libs="$PABOX_CLIENT_GPU_LIBRARY:$TGCOMPAT_LIBRARY_PATH"
    # Keep the Android launcher and GNU libGL out of the game library path.
    mkdir -p "$session/web-gl"
    ln -sf "$native/libpabox_web_gl.so" "$session/web-gl/libGL.so.1"
    unset PABOX_CLIENT_GPU_LIBRARY
fi
start_native_steam() {
    rm -f "$session/webhelper-started"
    if [ -n "${PRIDROID_STEAM_UPDATE_URL:-}" ]; then
        set -- "$@" -overridepackageurl "$PRIDROID_STEAM_UPDATE_URL"
    fi
    run_desktop --link2symlink --kill-on-exit -r "$root" -w "$steam" \
        -b "$app_data:$app_data" -b "$app_data:$app_alias" -b "$native:$native" \
        -b /system:/system -b /system/bin:/bin -b "$session/helper:/bin/bash" -b /apex:/apex \
        -b /proc:/proc -b /dev:/dev -b /sys:/sys -b /linkerconfig:/linkerconfig \
        -b /linkerconfig/ld.config.txt:/linkerconfig/ld.config.txt \
        -b /vendor:/vendor -b /odm:/odm -b /system_ext:/system_ext -b /product:/product \
        -b "$session:/tmp" -b "$session/shm:/dev/shm" \
        -b "$session/shm:/data/data/com.termux/files/usr/tmp" \
        /system/bin/env -u LD_PRELOAD -u LD_LIBRARY_PATH \
        "$ldr" --argv0 "$client/steam" --library-path "$desktop_libs" \
        --preload "$TGCOMPAT_EXEC_LD_PRELOAD" "$client/steam" "$@" \
        > "$session/steam.log" 2>&1 &
    steam_pid=$!
}
remove_applied_steam_archives() (
    packages=$steam/package
    installed=$packages/steam_client_linuxarm64.installed
    manifest=$packages/steam_client_linuxarm64.manifest
    [ -s "$installed" ] && [ -s "$manifest" ] || return 0
    [ ! -e "$packages/steam_client_linuxarm64" ] || return 0

    # Steam can cold-start from the installed files without the applied update archives.
    sed -nE 's/^[[:space:]]*"(file|zipvz)"[[:space:]]+"([A-Za-z0-9_][A-Za-z0-9_.-]*\.zip\.(vz\.)?[0-9a-f]{40}(_[0-9]+)?)"[[:space:]]*$/\2/p' \
        "$manifest" | while IFS= read -r name; do
        archive=$packages/$name
        # A newer archive may belong to an update that has not been applied yet.
        [ -f "$archive" ] && [ ! "$archive" -nt "$installed" ] || continue
        rm -f -- "$archive" || true
    done
)

check_steam_license() {
    [ -s "$session/license-check-request" ] || return 0
    mv -f "$session/license-check-request" "$session/license-check-pending" || return 0
    request=$(cat "$session/license-check-pending")
    case "$request" in ''|*[!0-9-]*) return 0 ;; esac
    probe_result=0
    LD_LIBRARY_PATH="$native:$linux_libs" LD_PRELOAD="$native/libpridroid_steam_talloc.so" \
        timeout -s KILL 25 "$proot" --link2symlink --kill-on-exit -r / -w "$steam" \
        -b "$session:/tmp" -b "$session/shm:/dev/shm" \
        /system/bin/env -u LD_PRELOAD -u LD_LIBRARY_PATH -u SteamAppId -u SteamGameId \
        "$ldr" --argv0 "$session/steam-license-probe" --library-path "$TGCOMPAT_LIBRARY_PATH" \
        --preload "$TGCOMPAT_EXEC_LD_PRELOAD" "$session/steam-license-probe" "$client/steamclient.so" \
        > "$session/license-check.log" 2>&1 || probe_result=$?
    case "$probe_result" in
        0) verdict=owned ;;
        10) verdict=not-owned ;;
        13) verdict=owned-offline ;;
        *) verdict=unavailable ;;
    esac
    printf '%s %s\n' "$request" "$verdict" > "$session/license-check-result.new"
    mv -f "$session/license-check-result.new" "$session/license-check-result"
}

wait_for_steam_client() {
    last_update=
    while [ ! -f "$session/webhelper-started" ]; do
        check_steam_license
        kill -0 "$steam_pid" 2>/dev/null || return 22
        # If Valve changes the interpreter, fail explicitly instead of spinning forever.
        if grep -Fq "steamwebhelper.sh: No such file" "$session/steam.log"; then
            printf 'Steam web helper interpreter unavailable\n' >&2
            return 23
        fi
        update=$(tail -n 30 "$session/steam.log" |
            sed -n -e 's/^.*Set percent complete: \([0-9][0-9]*\)[[:space:]]*$/update:\1/p' \
                -e 's/^.*Set status message: Extracting package.*$/extracting/p' | tail -n 1)
        if [ -n "$update" ] && [ "$update" != "$last_update" ]; then
            printf '%s\n' "$update" > "$session/state.new"
            mv -f "$session/state.new" "$session/state"
            last_update=$update
        fi
        sleep 1
    done

    # The helper can start just before the PID file is published. Never use
    # a stale PID for shutdown or accept a session from a previous launch.
    checks=0
    while :; do
        kill -0 "$steam_pid" 2>/dev/null || return 22
        candidate=$(tr -d '[:space:]' 2>/dev/null < "$home/.steam/steam.pid") || candidate=
        case "$candidate" in
            ""|*[!0-9]*|0|1) ;;
            *)
                if kill -0 "$candidate" 2>/dev/null &&
                        tr '\000' '\n' 2>/dev/null < "/proc/$candidate/environ" | grep -Fxq "STEAM_TMP=$session"; then
                    steam_main=$candidate
                    break
                fi
                ;;
        esac
        checks=$((checks + 1))
        if [ "$checks" -ge 20 ]; then
            printf 'Steam PID unavailable for this session\n' >&2
            return 23
        fi
        sleep .1
    done
    remove_applied_steam_archives
}

# Login is a shared client concern, independent of the current screen.
steam_signed_in() {
    [ -f "$login_log" ] || return 1
    if [ "$(wc -c < "$login_log")" -lt "$((login_offset - 1))" ]; then login_offset=1; fi
    login_state=$(tail -c "+$login_offset" "$login_log" |
        sed -n 's/^.*SetLoginState: \([A-Za-z][A-Za-z]*\) - OK.*$/\1/p' | tail -n 1)
    [ "$login_state" = Success ] || return 1
    [ -s "$session/license-check-granted" ] && grep -q "^online " "$session/license-check-granted"
}

start_client() {
    "$native/libpridroid_steam_ipc.so" --socket "$broker" > "$session/ipc.log" 2>&1 &
    broker_pid=$!
    checks=0
    until [ -S "$broker" ]; do
        [ "$checks" -lt 60 ] && kill -0 "$broker_pid" 2>/dev/null || exit 21
        checks=$((checks + 1))
        sleep 0.25
    done

    if [ -n "${PRIDROID_WORKSHOP_PROXY_PAC:-}" ] &&
            [ -s "$native/libpabox_workshop_certutil.so" ] && [ -s "$session/workshop-ca.der" ]; then
        prepare_workshop_trust > "$session/workshop-trust.log" 2>&1 ||
            printf 'Workshop HTTPS forwarding unavailable, keeping TLS tunnels\n' >&2
    fi

    # The Linux client invokes steamwebhelper.sh with a /bin/bash shebang. Provide
    # its interpreter inside this PRoot only, before the first launch. This keeps
    # the original script intact for the Steam updater and avoids a failed exec.
cat > "$session/helper" <<'STEAM_WEBHELPER'
#!/system/bin/sh
case "$1" in
    */steamwebhelper.sh|steamwebhelper.sh) shift ;;
    *) exec /system/bin/sh "$@" ;;
esac
# Keep Chromium's background throttling and avoid speculative page rendering.
# Merge with Steam's feature list rather than overriding it with a second switch.
disabled=Prerender2,Vulkan
for arg do
    shift
    case "$arg" in
        --disable-background-timer-throttling|--disable-renderer-backgrounding|--disable-backgrounding-occluded-windows) ;;
        --disable-gpu|--disable-gpu=*|--disable-gpu-compositing|--disable-gpu-compositing=*|\
        --disable-gpu-early-init|--disable-gpu-rasterization|--use-gl=*|--use-angle=*) ;;
        --browser-subprocess-path=*|--no-zygote|--ignore-gpu-blocklist|--enable-gpu-rasterization) ;;
        --disable-features=*) disabled="${arg#*=},$disabled" ;;
        *) set -- "$@" "$arg" ;;
    esac
done
# Initialize before Steam collects GPU capabilities and decides whether to use compositing.
# The GPU process needs its own Bionic entry point before glibc starts.
# Forking it from Chromium's GNU zygote would bypass the worker.
set -- "$@" "--disable-features=$disabled" --use-gl=angle --use-angle=gles \
    --no-zygote \
    --enable-gpu-rasterization --ignore-gpu-blocklist
# Use the session bind mount for Chromium's temporary sockets.
export TMPDIR=/tmp
export TGCOMPAT_PROC_SELF_EXE="$PRIDROID_STEAM_CLIENT/steamwebhelper"
cd "$PRIDROID_STEAM_CLIENT" || exit 1
if [ -n "${PRIDROID_WORKSHOP_PROXY_PAC:-}" ]; then
    set -- "$@" "--proxy-pac-url=$PRIDROID_WORKSHOP_PROXY_PAC"
fi
if [ -n "${PRIDROID_STEAM_UI_SCALE:-}" ]; then
    set -- "$@" "--force-device-scale-factor=$PRIDROID_STEAM_UI_SCALE"
fi
[ -x "$PRIDROID_STEAM_CLIENT/steamwebhelper" ] || exit 1
: > "$STEAM_TMP/webhelper-started" || exit 1
exec "$TGCOMPAT_LD_SO" --argv0 "$PRIDROID_STEAM_CLIENT/steamwebhelper" \
    --library-path "$TGCOMPAT_LIBRARY_PATH" --preload "$PABOX_WEB_LAUNCH:$TGCOMPAT_EXEC_LD_PRELOAD" \
    "$PRIDROID_STEAM_CLIENT/steamwebhelper" "$@" --disable-dev-shm-usage \
    >> "$STEAM_TMP/webhelper.log" 2>&1
STEAM_WEBHELPER
    chmod 700 "$session/helper"
    export PRIDROID_STEAM_CLIENT="$client" TGCOMPAT_PROC_SELF_EXE="$client/steam"
    login_log="$steam/logs/steamui_login.txt"

    set -- -nobootstrapperupdate
    if [ -n "${PRIDROID_STEAM_UI_SCALE:-}" ]; then
        set -- "$@" -forcedesktopscaling "$PRIDROID_STEAM_UI_SCALE"
    fi
    if [ -n "${PRIDROID_STEAM_LANGUAGE:-}" ]; then set -- "$@" -language "$PRIDROID_STEAM_LANGUAGE"; fi
    # DesktopRequests opens the requested page once Steam is ready, including cold starts.
    # Keep the first sign-in flow visible when there is no remembered user.
    if [ -s "$steam/config/loginusers.vdf" ]; then
        set -- "$@" -silent
    fi

    retried_native_start=0
    while :; do
        login_offset=1
        if [ -f "$login_log" ]; then
            login_offset=$(($(wc -c < "$login_log") + 1))
        fi
        start_native_steam "$@"
        if wait_for_steam_client; then
            break
        else
            failure=$?
        fi

        # Retry a native-client crash during bootstrap once.
        if [ "$retried_native_start" -ne 0 ] ||
                ! grep -q 'terminated with signal 11' "$session/steam.log"; then
            exit "$failure"
        fi
        printf 'retrying\n' > "$session/state"
        stop_steam
        steam_pid=
        steam_main=
        stop_steam_webhelpers
        mv -f "$session/steam.log" "$session/steam-initial-crash.log"
        retried_native_start=1
    done
}

client_alive() {
    [ "$backend" = local ] || kill -0 "$steam_pid" 2>/dev/null
}

open_account() {
    [ -p "$pipe" ] && send_steam_command 'steam://open/main'
}

open_workshop() {
    steam_signed_in || return 26
    [ -p "$pipe" ] || return 1
    case "$1" in
        https://steamcommunity.com/*) send_steam_command "steam://openurl/$1" ;;
        *) send_steam_command 'steam://url/SteamWorkshopPage/233450' ;;
    esac
}

# Use boot time to correlate the shell with Android elapsedRealtime. Never log argv or paths.
trace_launch() {
    if read -r boot ignored 2>/dev/null < /proc/uptime; then
        stamp="boot_s=$boot"
    else
        stamp="epoch_s=$(date +%s 2>/dev/null || echo unknown)"
    fi
    printf '%s shell %s\n' "$stamp" "$1" >> "$session/startup.log" || :
}

launch_stage() {
    game_stage=$1
    trace_launch "stage=$game_stage"
}

# Use the same translator and GPU worker for both launch paths.
run_worker() {
    game_dir=$game
    preloads="$worker/libpridroid_worker_egl.so"
    if [ "$1" = direct ]; then
        game_dir=$(cat "$session/local-game-path") || return 1
        preloads="$preloads:$native/libpridroid_steam_posix_shm.so"
    fi
    printf '%s\n' "$1" > "$session/game-backend"
    worker_mode=$1
    launch_stage worker
    trace_launch "path=$worker_mode translator=${translator##*/} renderer=$renderer backend=$mgl_backend audio=$audio_driver"
    # Only the game translator should emit native and guest signal backtraces.
    set -- /system/bin/env $cache_policy BOX64_SHOWSEGV=1 BOX64_SHOWBT=1 PABOX_STEAM_FUTEX="$launch_mode" \
        MG_DIR_PATH="$renderer_config" MG_ANGLE_DIR= \
        PABOX_RENDERER="${renderer%-vulkan}" MOBILEGL_BACKEND_TYPE="$mgl_backend" \
        SFPEW_EGL="$renderer_library" PABOX_SFPEW="$native/libSimpleFPEWrapper.so" \
        SDL_VIDEODRIVER=x11 \
        BOX64_LIBGL="$worker/libpridroid_worker_egl.so" \
        SDL_VIDEO_GL_DRIVER=libGL.so.1 BOX64_EMULATED_LIBS=libSDL2-2.0.so.0 \
        /system/bin/sh -c 'exec "$@"' sh "$worker_host" \
        --game "$worker/ld-linux-aarch64.so.1" "$worker:$linux_libs" \
        "$preloads" "$translator" \
        "$game_dir/PrisonArchitect.x86_64" "$session/gpu.sock"
    if [ "$worker_mode" = proot ]; then
        run_game "$@"
        return $?
    fi
    (
        cd "$game_dir" || exit 1
        unset LD_PRELOAD LD_LIBRARY_PATH
        export GCONV_PATH="$session/game-gconv${GCONV_PATH:+:$GCONV_PATH}"
        exec "$@"
    ) > "$session/game.log" 2>&1 &
    game_pid=$!
    wait_for_game
}

run_game() {
    set -- /system/bin/env -u LD_PRELOAD "GCONV_PATH=$session/game-gconv${GCONV_PATH:+:$GCONV_PATH}" "$@"
    if [ -s "$session/game-bindings" ]; then
        while IFS= read -r binding; do
            set -- -b "$binding" "$@"
        done < "$session/game-bindings"
    fi
    run_proot --sysvipc --link2symlink --kill-on-exit -r / \
        -b "$session:/tmp" -b "$session/shm:/dev/shm" \
        -b "$session/resolv.conf:/etc/resolv.conf" \
        -b "$runtime/ld-linux-aarch64.so.1:/lib/ld-linux-aarch64.so.1" \
        -b "$runtime/software-gl/etc/fonts:/etc/fonts" \
        -b "$runtime/software-gl/usr/share/fonts/truetype:/usr/share/fonts/truetype" \
        "$@" > "$session/game.log" 2>&1 &
    game_pid=$!
    wait_for_game
}

wait_for_game() {
    trace_launch "worker_started pid=$game_pid"
    while [ "$backend" != local ] && kill -0 "$game_pid" 2>/dev/null; do
        client_alive || return 24
        check_steam_license
        if [ -f "$session/open-account" ]; then
            rm -f "$session/open-account"
            open_account || printf 'Unable to open Steam account\n' >&2
        elif [ -f "$session/open-workshop" ]; then
            mv -f "$session/open-workshop" "$session/workshop-opening" || continue
            workshop_url=$(cat "$session/workshop-opening")
            rm -f "$session/workshop-opening"
            open_workshop "$workshop_url" || printf 'Unable to open Steam Workshop\n' >&2
        fi
        sleep 2
    done
    result=0
    wait "$game_pid" || result=$?
    game_pid=
    worker_exit=$result
    # Shell statuses can also be explicit process exit codes; signal names are hints only.
    case "$worker_exit" in
        132) trace_launch "signalHint=SIGILL" ;;
        134) trace_launch "signalHint=SIGABRT" ;;
        135) trace_launch "signalHint=SIGBUS" ;;
        137) trace_launch "signalHint=SIGKILL" ;;
        139) trace_launch "signalHint=SIGSEGV" ;;
        143) trace_launch "signalHint=SIGTERM" ;;
    esac
    return "$result"
}

same_steam_account() {
    [ -n "$launch_grant" ] && [ -s "$session/license-check-granted" ] &&
        [ "$launch_grant" = "$(cat "$session/license-check-granted")" ]
}

launch_game() {
    launch_stage admission
    if [ "$launch_mode" = steam ]; then
        same_steam_account || return 26
    fi
    # A verified Steam launch requires registration even when all depot files were bundled.
    if [ ! -f "$session/game-ready" ]; then
        if ! steam_signed_in; then
            printf 'account-required\n' > "$session/state"
            return 26
        fi
        launch_stage installation
        printf 'install\n' > "$session/state"
        ui_log="$steam/logs/webhelper_js.txt"
        if [ -f "$ui_log" ]; then
            wc -c < "$ui_log" > "$session/install-eula-offset"
        else
            printf '0\n' > "$session/install-eula-offset"
        fi
        send_steam_command '+app_install 233450' || return 25
        manifest="$steam/steamapps/appmanifest_233450.acf"
        checks=0
        until [ -f "$manifest" ] || [ "$checks" -ge 12 ]; do
            check_steam_license
            client_alive || return 24
            checks=$((checks + 1))
            sleep .5
        done
        if [ ! -f "$manifest" ]; then
            printf 'install-confirm\n' > "$session/state"
            send_steam_command 'steam://install/233450' || return 25
            until [ -f "$manifest" ]; do
                check_steam_license
                client_alive || return 24
                sleep .5
            done
            printf 'install\n' > "$session/state"
        fi
        until [ -f "$session/game-ready" ]; do
            check_steam_license
            client_alive || return 24
            sleep 1
        done
    fi

    if [ "$launch_mode" = steam ]; then
        same_steam_account || return 26
    fi
    audio_driver=dummy
    if [ -s "$session/alsa.conf" ]; then audio_driver=alsa; fi

    # Match the game to the private X11 screen and undo the old intro override once.
    launch_stage preferences
    preferences_dir="$home/.Prison Architect"
    preferences="$preferences_dir/preferences.txt"
    intro_restored="$preferences_dir/.pabox-intro-restored"
    mkdir -p "$preferences_dir" || return 1
    preferences_tmp=$(mktemp "$preferences_dir/.pridroid-preferences.XXXXXX") || return 1
    intro_edit=
    if [ ! -f "$intro_restored" ]; then
        intro_edit='/^[[:space:]]*ShowAttractScreen[[:space:]]/d'
    fi
    {
        if [ -f "$preferences" ]; then
            sed -e '/^[[:space:]]*ScreenW[[:space:]]/d' \
                -e '/^[[:space:]]*ScreenH[[:space:]]/d' \
                -e '/^[[:space:]]*ScreenWindowed[[:space:]]/d' \
                -e "$intro_edit" \
                -e '/^[[:space:]]*UiScale[[:space:]]/d' "$preferences"
        fi
        printf '\nScreenW %s\nScreenH %s\nScreenWindowed true\nUiScale %s\n' "$screen_width" "$screen_height" "$ui_scale"
        if [ -n "$intro_edit" ]; then
            printf 'ShowAttractScreen true\n'
        fi
    } > "$preferences_tmp" || return 1
    mv -f "$preferences_tmp" "$preferences" || return 1
    if [ -n "$intro_edit" ]; then
        touch "$intro_restored" || true
    fi

    # The game uses UTF-32LE for save labels and SDL text. Our glibc has an
    # equivalent little-endian conversion built in under the name UCS-4LE.
    launch_stage encoding
    mkdir -p "$session/game-gconv" || return 1
    printf 'alias UTF-32LE// UCS-4LE//\n' > "$session/game-gconv/gconv-modules" || return 1

    game_preload=
    if [ "$backend" = steam ]; then
        export PRIDROID_WORKSHOP_REQUEST="$session/workshop-from-game"
        game_preload="$session/steam-workshop-link.so"
    fi
    if [ -s "$session/game-touch-state" ]; then
        export PABOX_TOUCH_STATE="$session/game-touch-state"
        game_preload="${game_preload:+$game_preload:}$session/game-touch-state.so"
    fi
    game_has_run=1
    printf 'game\n' > "$session/state"
    guest="$runtime/guest-libs"
    steam_game_libs="$game/lib64:$guest/lib:$app_data/files/dependencies/linux-x86_64"
    if [ "$launch_mode" = steam ]; then steam_game_libs="$steam_game_libs:$home/.steam/sdk64"; fi
    launch_stage game-directory
    cd "$game" || return 1

    export BOX64_DYNAREC=1 BOX64_DYNAREC_CALLRET=0 BOX64_LOG=1 BOX64_LD_LIBRARY_PATH="$steam_game_libs"
    export SteamAppId=233450 SteamGameId=233450
    export SDL_AUDIODRIVER="$audio_driver" ALSA_CONFIG_PATH="$session/alsa.conf"
    worker_host="$native/libpridroid_worker_egl_host.so"
    # Run exactly the selected renderer once, including for a reused Steam session.
    launch_stage renderer
    renderer=$(cat "$session/engine") || return 9
    mgl_backend=DirectGLES
    case "$renderer" in
        mobilegl-vulkan) renderer_library="$native/libMobileGL.so"; mgl_backend=DirectVulkan ;;
        mobilegl) renderer_library="$native/libMobileGL.so" ;;
        mobileglues) renderer_library="$native/libmobileglues.so" ;;
        *) trace_launch "failure=invalid-renderer"; return 9 ;;
    esac
    if [ -z "$worker" ]; then
        trace_launch "failure=worker-directory-unavailable"
        return 9
    fi
    if [ ! -S "$session/gpu.sock" ]; then
        trace_launch "failure=gpu-socket-missing"
        return 9
    fi
    if [ ! -x "$worker_host" ]; then
        trace_launch "failure=worker-host-not-executable"
        return 9
    fi
    if [ ! -r "$renderer_library" ]; then
        trace_launch "failure=renderer-library-unreadable renderer=$renderer"
        return 9
    fi
    launch_stage shader-config
    if [ -f "$app_data/cache/steam-gpu-timings" ]; then export PRIDROID_WORKER_TIMINGS=1; fi
    renderer_config="$home/shader-cache/$renderer-v1"
    mkdir -p "$renderer_config" || return 9
    if [ "$renderer" = mobileglues ]; then
        printf '{"enableANGLE":2}\n' > "$renderer_config/config.json" || return 9
    fi
    translator="$runtime/box64-linux"
    cache_policy=
    if [ -s "$session/game-touch-state" ] && [ -x "$native/libpabox_box64.so" ]; then
        translator="$native/libpabox_box64.so"
        cache_policy=BOX64_DYNACACHE=0
    else
        # The stock translator lacks the directory-path fix in PABox's Box64.
        game_preload="${game_preload:+$game_preload:}$game/lib64/libsndio.so.6.1"
    fi
    export BOX64_LD_PRELOAD="$game_preload"
    path=proot
    if [ "$backend" = local ] && [ -s "$session/local-game-path" ]; then path=direct; fi
    printf 'Launching %s + SimpleFPEWrapper\n' "$renderer" >&2
    [ -x "$translator" ] || trace_launch "warning=translator-not-executable"
    [ -r "$worker/libpridroid_worker_egl.so" ] || trace_launch "warning=worker-egl-unreadable"
    [ -r "$native/libSimpleFPEWrapper.so" ] || trace_launch "warning=fpe-library-unreadable"
    [ -r "$game/PrisonArchitect.x86_64" ] || trace_launch "warning=game-binary-unreadable"
    worker_status=0
    run_worker "$path" || worker_status=$?
    if grep -Eq 'First (nonblack|Vulkan) GPU frame delivered to Android' "$session/game.log"; then
        frame_marker=present
    else
        frame_marker=missing
    fi
    [ "$worker_status" -eq 0 ] || return "$worker_status"
    if [ "$frame_marker" = missing ]; then
        launch_stage first-frame
        trace_launch "failure=no-first-frame"
        return 9
    fi

}

request_workshop() {
    if open_workshop ""; then
        printf 'workshop\n' > "$session/state"
    else
        result=$?
        [ "$result" -eq 26 ] || return "$result"
        printf 'account-required\n' > "$session/state"
    fi
}

run_requested_game() {
    # Never report an SDK failure left by an earlier launch in this session.
    : > "$session/game.log"
    worker_exit=none
    frame_marker=unknown
    trace_launch "begin mode=$launch_mode session=$backend"
    result=0
    launch_game || result=$?
    trace_launch "stage=$game_stage result=$result workerExit=$worker_exit frameMarker=$frame_marker"
    if ! client_alive; then
        trace_launch "outcome=client-exited"
        exit 24
    fi
    if [ "$result" -eq 26 ]; then
        trace_launch "outcome=sign-in-required"
        printf 'account-required\n' > "$session/state"
    elif [ "$launch_mode" = steam ] && [ -f "$session/game.log" ] &&
            grep -Fq '[SteamWrapper] Failed to launch game through Steam.' "$session/game.log"; then
        # The original game's failed SDK initialization exits with status zero.
        trace_launch "outcome=steam-init-failed"
        printf 'steam-init-failed\n' > "$session/state"
    elif [ "$result" -eq 0 ]; then
        trace_launch "outcome=idle"
        printf 'idle\n' > "$session/state"
    else
        trace_launch "outcome=game-failed"
        printf 'game-failed\n' > "$session/state"
    fi
}

if [ "$backend" = local ]; then
    # No Steam process, account monitor or command pipe. Keep X11 for another local launch.
    printf 'idle\n' > "$session/state"
    while :; do
        until [ -f "$session/open-game" ]; do sleep .25; done
        [ "$(cat "$session/open-game")" = local ] && [ -f "$session/game-ready" ] || exit 25
        rm -f "$session/open-game"
        launch_mode=local
        run_requested_game
    done
fi

start_client
printf 'idle\n' > "$session/state"

while client_alive; do
    check_steam_license
    if [ -f "$session/open-game" ]; then
        launch_request=$(cat "$session/open-game")
        rm -f "$session/open-game"
        case "$launch_request" in
            "steam "*) launch_mode=steam; launch_grant=${launch_request#steam } ;;
            local) launch_mode=local; launch_grant= ;;
            *) trace_launch "failure=invalid-launch-request"; printf 'game-failed\n' > "$session/state"; continue ;;
        esac
        run_requested_game
    elif [ -f "$session/open-account" ]; then
        rm -f "$session/open-account"
        open_account || exit 25
        printf 'account\n' > "$session/state"
    elif [ -f "$session/open-workshop" ]; then
        rm -f "$session/open-workshop"
        request_workshop || exit 25
    fi
    sleep .25
done
result=0
wait "$steam_pid" || result=$?
steam_pid=
exit "$result"
