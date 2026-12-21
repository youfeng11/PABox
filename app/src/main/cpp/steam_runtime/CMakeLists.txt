add_executable(steam_peer_lsof ../steam_peer_lsof.c)
set_target_properties(steam_peer_lsof PROPERTIES
    PREFIX "lib"
    SUFFIX ".so"
    OUTPUT_NAME "pridroid_steam_lsof")
target_compile_options(steam_peer_lsof PRIVATE -Wall -Wextra -Werror)

add_executable(pabox_game_trace ../game_trace.c)
set_target_properties(pabox_game_trace PROPERTIES PREFIX "lib" SUFFIX ".so")
target_compile_options(pabox_game_trace PRIVATE -Wall -Wextra -Werror)

# The Linux client loads these plugins with glibc. Keep Android's default
# libraries out of their dependency list.
set(CMAKE_C_STANDARD_LIBRARIES "")
foreach(steam_preload IN ITEMS steam_posix_shm steam_peer_lsof_direct)
    add_library(${steam_preload}_compat SHARED ../${steam_preload}.c)
    target_compile_options(${steam_preload}_compat PRIVATE
        --target=aarch64-linux-gnu -U_FORTIFY_SOURCE
        -fno-builtin -fvisibility=hidden -Wall -Wextra -Werror
        -isystem "${CMAKE_SYSROOT}/usr/include/aarch64-linux-android")
    target_link_options(${steam_preload}_compat PRIVATE
        --target=aarch64-linux-gnu -nostdlib
        -Wl,--unresolved-symbols=ignore-all)
    set_target_properties(${steam_preload}_compat PROPERTIES
        OUTPUT_NAME "pridroid_${steam_preload}")
endforeach()
