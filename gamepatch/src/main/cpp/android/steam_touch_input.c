#include <jni.h>
#include "game_touch_wire.h"

JNIEXPORT void JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_queueTouchZoom(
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
Java_com_youfeng_pabox_gamepatch_GameTouchState_queueTouchDrag(
        JNIEnv *env, jclass type, jobject buffer, jint gesture, jint x, jint y,
        jint end_x, jint end_y, jint dx, jint dy, jint flags) {
    (void) type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    const uint32_t write = __atomic_load_n(&state->drag_write, __ATOMIC_RELAXED);
    const uint32_t read = __atomic_load_n(&state->drag_read, __ATOMIC_ACQUIRE);
    if (write - read >= PABOX_DRAG_QUEUE_CAPACITY) return;
    state->drags[write % PABOX_DRAG_QUEUE_CAPACITY] = (TouchDrag){
        .gesture = (uint32_t)gesture,
        .x = (uint16_t)x, .y = (uint16_t)y,
        .end_x = (uint16_t)end_x, .end_y = (uint16_t)end_y, .flags = (uint16_t)flags,
        .dx = dx, .dy = dy,
    };
    __atomic_store_n(&state->drag_write, write + 1, __ATOMIC_RELEASE);
}

JNIEXPORT void JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_queueTouchPlacement(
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

JNIEXPORT jlong JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_readTouchArea(
        JNIEnv *env, jclass type, jobject buffer) {
    (void) type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    return (jlong)__atomic_load_n(&state->area_bounds, __ATOMIC_ACQUIRE);
}

JNIEXPORT jint JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_readTouchAreaSize(
        JNIEnv *env, jclass type, jobject buffer) {
    (void) type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    return (jint)__atomic_load_n(&state->area_size, __ATOMIC_RELAXED);
}

JNIEXPORT jint JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_stateSize(JNIEnv *env, jclass type) {
    (void) env;
    (void) type;
    return sizeof(GameTouchState);
}

JNIEXPORT void JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_queueEscapeTarget(
        JNIEnv *env, jclass type, jobject buffer, jint x, jint y, jint radius, jboolean context) {
    (void)type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    const uint64_t command = ((uint64_t)(context ? 2 : 1) << 56) |
        ((uint64_t)(uint16_t)radius << 32) | ((uint32_t)(uint16_t)x << 16) | (uint16_t)y;
    __atomic_store_n(&state->escape_enabled, 1, __ATOMIC_RELAXED);
    __atomic_store_n(&state->pending_escape, command, __ATOMIC_RELEASE);
}
JNIEXPORT jlong JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_readEscapeFeedback(JNIEnv *env, jclass type, jobject buffer) {
    (void)type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    return (jlong)__atomic_load_n(&state->escape_feedback, __ATOMIC_ACQUIRE);
}
JNIEXPORT void JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_clearEscapeTarget(JNIEnv *env, jclass type, jobject buffer) {
    (void)type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    __atomic_store_n(&state->escape_enabled, 0, __ATOMIC_RELAXED);
    __atomic_store_n(&state->pending_escape, 0, __ATOMIC_RELAXED);
}

JNIEXPORT void JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_cycleEscapeTarget(JNIEnv *env, jclass type, jobject buffer) {
    (void)type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    __atomic_store_n(&state->pending_escape, (uint64_t)3 << 56, __ATOMIC_RELEASE);
}

JNIEXPORT void JNICALL
Java_com_youfeng_pabox_gamepatch_GameTouchState_pickUpFloorItem(JNIEnv *env, jclass type, jobject buffer) {
    (void)type;
    GameTouchState *state = (*env)->GetDirectBufferAddress(env, buffer);
    __atomic_store_n(&state->pending_escape, (uint64_t)4 << 56, __ATOMIC_RELEASE);
}
