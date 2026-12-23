# Steam desktop graphics

The Steam client uses a GNU/Linux AArch64 MobileGL frontend. The Android
executable runs a DirectGLES server on a private Unix socket for the lifetime
of the desktop session. The frontend shares memory with that server.
Keep the Android libraries in jniLibs and the GNU libraries in assets.
The game loads the same Android library in its own process.

The two builds use MobileGL 5bfe17d79bcac463296bdcf1427933279d785e5e
with the local 16 KiB page-size changes (MemoryPage and PersistentMapTracker).
Build the Android arm64-v8a server and library together. Enable
MOBILEGL_BUILD_DISAGGREGATED for both targets and disable
MOBILEGL_BUILD_DISAGGREGATED_INPROC for the GNU client. Link the latter
against the GNU Vulkan loader, libstdc++ and libgcc_s in the runtime.
Replace the frontend and server together when updating the wire protocol.
Update the extraction directory version and asset sizes in
SteamRuntimeProvisioner.prepareClientGraphics on every replacement.

Xvfb uses a 24-bit screen without MIT-SHM. GLX uses MobileGL PutImage.
The EGL adapter supports X11 window creation at the initial window size
and full-frame presentation via a remote pbuffer and CPU readback.
Clients should recreate the surface on resize. Damage swaps present
the entire surface. Neither path is zero-copy.

Build the EGL adapter with the Linux frontend in the current directory
and the AArch64 GNU sysroot containing X11, EGL and GLES3 headers.

```sh
aarch64-linux-gnu-gcc -O2 -ffixed-x18 -fPIC -shared -Wall -Werror \
    -Wl,-Bsymbolic-functions,-z,defs,-z,max-page-size=16384,-soname,libEGL.so.1 \
    -o libEGL.so.1 desktop-egl.c ./libMobileGL.so -lX11 -ldl -pthread
```

For smoke tests, use separate visible X11 windows for GLX and EGL.
Check GL_RENDERER for the device GPU, swap solid colors, then read each
window through XGetImage. An occluded window can return undefined pixels.

The Steam desktop GLX adapter provides glXCreatePbuffer for clients that
need an offscreen context. An unmapped X11 window provides the dimensions
and XID for MobileGL's remote pbuffer. It relies on the pinned build using the window XID as the
GLX drawable. It does not provide native pixmap support.

```sh
aarch64-linux-gnu-gcc -O2 -ffixed-x18 -fPIC -shared -Wall -Werror \
    -Wl,-Bsymbolic-functions,-z,defs,-z,max-page-size=16384,-soname,libGL.so.1 \
    -o libGL.so.1 desktop-glx.c ./libMobileGL.so -lX11 -ldl
```

## Steam WebHelper

Keep Chromium on ANGLE with the GLES backend. Steam's CEF build can override
the browser subprocess path. The PABox Husk adapter in husk-steam.c routes
the GPU child to libpabox_web_host.so. Other Chromium processes use Husk. The
--no-zygote flag ensures the GPU process starts with its own Android loader.
The session's web-gl/libGL.so.1 points to the GNU libpabox_web_gl.so adapter.
It is first on the GPU child's library path only. The worker runs Android
EGL and GLES on the same thread as the GNU GLX client. Calls from other
threads are rejected.

Each session listens on web.sock. A 32-bit XID precedes each hardware
buffer packet. The GPU child blits its EGL pbuffer into AHardwareBuffer
and sends an acquire fence. Android samples the newest frame per drawable
via EGLImage, returning its release fence when the frame is superseded.
The compositor follows X11 stacking order and intersects each visible region
with its parent bounds. An eventfd wakes the display loop independently of
XDamage. Web-only draws reuse the resident desktop texture.

The receiver keeps the latest frame of up to 48 drawables, limiting the
retained frame payload to 16 MiB for popups narrower than 640 pixels and
96 MiB for other windows. These limits exclude driver allocations and
in-flight buffers. Tiny initialization surfaces (up to 8 pixels on either
axis), windows over budget, and sessions without working shared buffers
use the X11 readback path. The GPU process keeps its GLES backend
on both paths. The game uses a separate socket and presentation layer.

Build the two ARM64 binaries from the repository root with Python 3.11+,
NDK r29 and the AArch64 GNU sysroot containing X11 and GL headers.

```sh
python tools/steam-graphics/desktop/build-webhelper.py \
    --ndk "$ANDROID_NDK_HOME" --sysroot "$ARM64_SYSROOT" --bundle
```

Omit --bundle to leave the APK inputs untouched. The build uses the same
pinned glibc-worker SDK as the game, with a separate GLES-only dispatch table.
Keep /linkerconfig/ld.config.txt bound explicitly in the Steam root. Android
may permit reading that file while denying access to its parent directory.

Verify the newest Steam logs/webhelper_gpu.txt report after a cold start.
Check GL_RENDERER for ANGLE, the device GPU and OpenGL ES. Check that
gpu_compositing, rasterization and WebGL are enabled. A running GPU process
alone does not exclude SwiftShader. The session webhelper.log should show
the worker starting without repeated GPU crashes or rejected calls.

For presentation checks, open the Workshop and compare Android output with
Xvfb_screen0. On the direct path the webpage should update only on Android.
Check the session log for AHardwareBuffer submission, then exercise
scrolling, overlapping menus and reopening.

## Steam touchpad

The Steam Xvfb process loads `libpabox_touchpad.so` through the GNU loader's
`--preload` option. It registers an attached XI2 pointer of type `TOUCHPAD`
after the server initializes its core devices. No system input device or
elevated Android permission is needed. Local-only Xvfb omits the module.

Build from this directory with NDK Clang 29, a GNU/Linux arm64 sysroot and
Debian 13 arm64 headers from `xserver-xorg-dev` (Xorg 21.1.16),
`x11proto-dev` and `libpixman-1-dev`. Set `HEADERS` to the extracted
`usr/include`. The server provides the unresolved Xorg symbols at load time.

```sh
clang --target=aarch64-linux-gnu --sysroot="$SYSROOT" \
  -isystem "$SYSROOT/usr/include/aarch64-linux-gnu" -isystem "$HEADERS" \
  -isystem "$HEADERS/xorg" -isystem "$HEADERS/pixman-1" -fuse-ld=lld \
  -Wl,-z,max-page-size=16384 -Wall -Wextra -Werror -O2 -fPIC -shared -nostdlib \
  -fvisibility=hidden -Wl,--strip-all,-z,now,-z,relro touchpad.c \
  -o ../../../app/src/main/jniLibs/arm64-v8a/libpabox_touchpad.so
```

The input connection queries XI 2.1 devices once. The expected horizontal
and vertical axes are 2 and 3 with increment 1920. Android sends relative
XTEST device motion in sixteenths of a logical pixel, compensating for Steam
UI scaling. A zero sample establishes the initial position. Subsequent
samples leave the pointer over the original scroll target. The device type
and [scroll classes](https://www.x.org/releases/current/doc/inputproto/XI2proto.txt)
allow [Chromium](https://chromium.googlesource.com/chromium/src/+/refs/tags/126.0.6478.126/ui/events/x/events_x_utils.cc)
to distinguish scrolling from ordinary wheel ticks.

After updating Xvfb, check the packaged module's imports against its exports.
Open a workshop page and check `stage=steam-scroll mode=xi2` in startup.log.
A short slow swipe should match the finger distance in either direction.
Fling, touch to stop, and return to the game. Without a matching scroll
device, the session logs `mode=wheel` and retains the prior vertical wheel path.
