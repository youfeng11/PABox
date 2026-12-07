#include <jni.h>
#include "game_touch_wire.h"

JNIEXPORT void JNICALL
Java_com_youfeng_pabox_SteamDesktopActivity_queueTouchZoom(
        JNIEnv *env, jclass type, jobject buffer, jint log_scale, jint x, jint y) {
    (void) type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    const uint32_t focus = ((uint32_t)(uint16_t)x << 16) | (uint16_t)y;
    uint64_t before = __atomic_load_n(&state->pending_zoom, __ATOMIC_RELAXED);
    uint64_t after;
    do {
        const uint32_t accumulated = (uint32_t)(before >> 32) + (uint32_t)log_scale;
        after = ((uint64_t)accumulated << 32) | focus;
    } while (!__atomic_compare_exchange_n(&state->pending_zoom, &before, after, 1,
                                           __ATOMIC_RELEASE, __ATOMIC_RELAXED));
}

JNIEXPORT void JNICALL
Java_com_youfeng_pabox_SteamDesktopActivity_queueTouchPan(
        JNIEnv *env, jclass type, jobject buffer, jint dx, jint dy) {
    (void) type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    uint64_t before = __atomic_load_n(&state->pending_pan, __ATOMIC_RELAXED);
    uint64_t after;
    do {
        const uint32_t horizontal = (uint32_t)before + (uint32_t)dx;
        const uint32_t vertical = (uint32_t)(before >> 32) + (uint32_t)dy;
        after = ((uint64_t)vertical << 32) | horizontal;
    } while (!__atomic_compare_exchange_n(&state->pending_pan, &before, after, 1,
                                           __ATOMIC_RELEASE, __ATOMIC_RELAXED));
}

JNIEXPORT void JNICALL
Java_com_youfeng_pabox_SteamDesktopActivity_queueTouchPlacement(
        JNIEnv *env, jclass type, jobject buffer, jint command, jint x, jint y) {
    (void) type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    const uint64_t request = ((uint64_t)(uint32_t)command << 32) |
        ((uint32_t)(uint16_t)x << 16) | (uint16_t)y;
    if (command != PABOX_PLACE_TAP) {
        __atomic_store_n(&state->pending_placement, request, __ATOMIC_RELEASE);
        return;
    }

    uint64_t pending = __atomic_load_n(&state->pending_placement, __ATOMIC_RELAXED);
    do {
        // A new location can replace an earlier tap, but cannot swallow a confirmation or cancellation.
        if (pending && (pending >> 32) != PABOX_PLACE_TAP) return;
    } while (!__atomic_compare_exchange_n(&state->pending_placement, &pending, request, 1,
                                           __ATOMIC_RELEASE, __ATOMIC_RELAXED));
}
