fexlab_launch() {
    base="/data/user/0/com.youfeng.pabox.fexlab/cache/fexlab"
    game_dir=$(cat "$session/local-game-path") || return 1
    echo "$session" > "$base/latest"
    root="$base/root"
    mkdir -p "$root/lib64" "$root/etc" "$base/config" "$base/data" "$base/cache"
    cp "$guest/lib/ld-linux-x86-64.so.2" "$root/lib64/ld-linux-x86-64.so.2" || return 1
    chmod 700 "$root/lib64/ld-linux-x86-64.so.2"
    for n in libGL.so.1 libGLX.so.0 libOpenGL.so.0; do ln -sf "$worker/libpridroid_worker_egl.so" "$base/host/$n"; done
    ln -sf libGL.so.1 "$base/x64/libOpenGL.so.0"
    printf '%s\n' "$game_preload" > "$root/etc/ld.so.preload"
    export PABOX_LAB_REFERENCE="$runtime/profile/Steam/steamapps/common/Prison Architect/PrisonArchitect.x86_64"
    export PABOX_LAB_IR=7 PABOX_LAB_REPORT=1
    export PABOX_ISOLATED_GAME=1 FEX_ROOTFS="$root" FEX_SERVERSOCKETPATH=pa-fex-lab-233450 FEX_OUTPUTLOG=stderr FEX_SILENTLOG=0
    export FEX_APP_CONFIG_LOCATION="$base/config/" FEX_APP_DATA_LOCATION="$base/data/" FEX_APP_CACHE_LOCATION="$base/cache/"
    export FEX_THUNKHOSTLIBS="$base/thunks" FEX_ENV="LD_LIBRARY_PATH=$base/x64:$steam_game_libs"
    export SDL_VIDEODRIVER=x11 SDL_VIDEO_GL_DRIVER=libGL.so.1
    export PABOX_RENDERER="${renderer%-vulkan}" MOBILEGL_BACKEND_TYPE="$mgl_backend" MG_DIR_PATH="$renderer_config" MG_ANGLE_DIR=
    export SFPEW_EGL="$renderer_library" PABOX_SFPEW="$native/libSimpleFPEWrapper.so"
    preloads="$worker/libpridroid_worker_egl.so:$native/libpridroid_steam_posix_shm.so"
    printf 'direct\n' > "$session/game-backend"
    launch_stage worker
    printf '%s\n' "$worker" "$guest" "$game_dir" "$linux_libs" "$native" > "$base/paths"
    "$native/libpabox_fexld.so" --library-path "$base/gnu:$base/host" "$base/FEXServer" --foreground --persistent=360 >"$base/server.log" 2>&1 &
    spid=$!
    printf '%s\n' "$base" "$spid" >> "$base/paths"
    sleep .3
    (
        cd "$game_dir" || exit 1
        unset LD_LIBRARY_PATH LD_PRELOAD
        export GCONV_PATH="$session/game-gconv"
        exec "$worker_host" --game "$worker/ld-linux-aarch64.so.1" "$base/host:$worker:$linux_libs" "$preloads" "$base/FEX" "$game_dir/PrisonArchitect.x86_64" "$session/gpu.sock"
    ) > "$session/game.log" 2>&1 &
    game_pid=$!
    wait_for_game
    rc=$?
    kill "$spid" 2>/dev/null || :
    wait "$spid" 2>/dev/null || :
    cp "$session/game.log" "$base/last.log"
    echo "$rc" > "$base/result"
    return "$rc"
}
