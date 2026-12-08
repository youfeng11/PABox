cmake_minimum_required(VERSION 3.22.1)
project(pabox_gamepatch LANGUAGES C)
set(CMAKE_C_STANDARD 11)

add_library(pabox_game_touch SHARED android/steam_touch_input.c)
target_include_directories(pabox_game_touch PRIVATE shared)
