#include <android/bitmap.h>
#include <android/native_window_jni.h>
#include <arm_neon.h>
#include <jni.h>
#include <stdint.h>
#include <string.h>

static void copy_pixels(uint32_t width, uint32_t height, size_t stride, const uint8_t *source, void *pixels) {
    const uint8x16_t opaque = vdupq_n_u8(255);
    for (uint32_t y = 0; y < height; y++) {
        const uint8_t *row = source + (size_t) y * width * 4;
        uint8_t *target = (uint8_t *) pixels + (size_t) y * stride;
        uint32_t x = 0;
        for (; x + 16 <= width; x += 16) {
            uint8x16x4_t input = vld4q_u8(row + x * 4);
            uint8x16x4_t rgba = {{input.val[2], input.val[1], input.val[0], opaque}};
            vst4q_u8(target + x * 4, rgba);
        }
        for (; x < width; x++) {
            target[x * 4] = row[x * 4 + 2];
            target[x * 4 + 1] = row[x * 4 + 1];
            target[x * 4 + 2] = row[x * 4];
            target[x * 4 + 3] = 255;
        }
    }
}

JNIEXPORT jboolean JNICALL
Java_com_youfeng_pabox_SteamDesktopActivity_copyX11Frame(JNIEnv *env, jclass type,
                                                   jobject bitmap, jbyteArray image) {
    (void) type;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        (uint64_t) info.width * info.height * 4 != (uint64_t) (*env)->GetArrayLength(env, image)) {
        return JNI_FALSE;
    }

    void *pixels;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    const uint8_t *source = (*env)->GetPrimitiveArrayCritical(env, image, NULL);
    if (source == NULL) {
        AndroidBitmap_unlockPixels(env, bitmap);
        return JNI_FALSE;
    }

    copy_pixels(info.width, info.height, info.stride, source, pixels);
    (*env)->ReleasePrimitiveArrayCritical(env, image, (void *) source, JNI_ABORT);
    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL
Java_com_youfeng_pabox_SteamDesktopActivity_copyMappedX11Frame(JNIEnv *env, jclass type, jobject bitmap,
                                                         jobject image, jobject snapshot,
                                                         jboolean has_previous_frame) {
    (void) type;
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) {
        return -1;
    }
    const jlong bytes = (jlong) info.width * info.height * 4;
    const uint8_t *source = (*env)->GetDirectBufferAddress(env, image);
    uint8_t *staging = (*env)->GetDirectBufferAddress(env, snapshot);
    if (source == NULL || staging == NULL || (*env)->GetDirectBufferCapacity(env, image) != bytes
        || (*env)->GetDirectBufferCapacity(env, snapshot) != bytes) {
        return -1;
    }
    if (has_previous_frame && memcmp(source, staging, (size_t) bytes) == 0) return 0;

    void *pixels;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return -1;
    }
    // Freeze the pixel data for color conversion while Xvfb continues drawing.
    memcpy(staging, source, (size_t) bytes);
    copy_pixels(info.width, info.height, info.stride, staging, pixels);
    AndroidBitmap_unlockPixels(env, bitmap);
    return 1;
}

JNIEXPORT jint JNICALL
Java_com_youfeng_pabox_SteamDesktopActivity_presentMappedX11Frame(JNIEnv *env, jclass type, jobject surface,
                                                               jobject image, jobject snapshot, jint width,
                                                               jint height, jboolean has_previous_frame) {
    (void) type;
    if (width <= 0 || height <= 0) return -1;
    const jlong bytes = (jlong) width * height * 4;
    const uint8_t *source = (*env)->GetDirectBufferAddress(env, image);
    uint8_t *staging = (*env)->GetDirectBufferAddress(env, snapshot);
    if (source == NULL || staging == NULL || (*env)->GetDirectBufferCapacity(env, image) != bytes ||
        (*env)->GetDirectBufferCapacity(env, snapshot) != bytes) {
        return -1;
    }
    if (has_previous_frame && memcmp(source, staging, (size_t) bytes) == 0) return 0;

    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (window == NULL) return -1;
    const int format = WINDOW_FORMAT_RGBA_8888;
    if ((ANativeWindow_getWidth(window) != width || ANativeWindow_getHeight(window) != height ||
         ANativeWindow_getFormat(window) != format) &&
        ANativeWindow_setBuffersGeometry(window, width, height, format) != 0) {
        ANativeWindow_release(window);
        return -1;
    }

    ANativeWindow_Buffer buffer;
    int result = -1;
    if (ANativeWindow_lock(window, &buffer, NULL) == 0) {
        const int matches = buffer.width == width && buffer.height == height && buffer.format == format;
        if (matches) {
            memcpy(staging, source, (size_t) bytes);
            copy_pixels(width, height, (size_t) buffer.stride * 4, staging, buffer.bits);
        }
        if (ANativeWindow_unlockAndPost(window) == 0 && matches) result = 1;
    }
    ANativeWindow_release(window);
    return result;
}
