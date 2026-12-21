# glibc-worker graphics bridge

## Runtime

The game and WebHelper bridges use [glibc-worker v0.1.4](https://github.com/Eurya0x13/glibc-worker/releases/tag/v0.1.4).
The ARM64 SDK supplies its core libraries under `prefixes/core` and the
matching loader and libc under `borrowed`. Rebuild both hosts with the same SDK
and update the asset directory in SteamRuntimeProvisioner and the lab probe
whenever the runtime changes. The current directory is `steam-worker-v6`.

## PABox's default renderer

The game sends desktop OpenGL calls from the GNU domain through glibc-worker to
SimpleFPEWrapper and MobileGlues in the Android domain. The GLX adapter uses the
X11 drawable for sizing and presents an EGL pbuffer through shared GPU buffers.
The launcher forces ANGLE off in a private configuration and verifies the active
driver and both compatibility layers when the context becomes current.

Use these upstream revisions to build the Android ARM64 libraries:

- MobileGlues [e341beb88fea57e9e4153d36efa0ba1333f77dc0](https://github.com/MobileGL-Dev/MobileGlues/tree/e341beb88fea57e9e4153d36efa0ba1333f77dc0)
- SimpleFPEWrapper [566fb5f1eafea84af5ede4938de87b886862b076](https://github.com/MobileGL-Dev/SimpleFPEWrapper/tree/566fb5f1eafea84af5ede4938de87b886862b076)

Initialize each checkout's submodules. Apply [mobileglues-resolver.patch](mobileglues-resolver.patch)
to MobileGlues. Apply [sfpew-alpha-texture.patch](sfpew-alpha-texture.patch)
followed by [sfpew-direct-client-array-upload.patch](sfpew-direct-client-array-upload.patch)
to SimpleFPEWrapper.
Configure CMake for Android NDK r29, arm64-v8a, API 30, c++_static and Release.
Use the MobileGlues-cpp directory and the SimpleFPEWrapper repository root as
the respective CMake source directories. Set `CMAKE_SHARED_LINKER_FLAGS=-Wl,-Bsymbolic-functions`
for SimpleFPEWrapper so its compatibility entries bind to that library's own definitions.

Package the two libraries and bridge from the PABox checkout:

```sh
python tools/steam-graphics/glibc-worker/build-worker.py --ndk PATH_TO_NDK --sysroot PATH_TO_ARM64_SYSROOT \
  --desktop-gl-headers PATH_TO_SFPEW/include --mobileglues PATH_TO/libmobileglues.so \
  --sfpew PATH_TO/libSimpleFPEWrapper.so --bundle
```

Also rebuild the WebHelper with `python tools/steam-graphics/desktop/build-webhelper.py --ndk PATH_TO_NDK --sysroot PATH_TO_ARM64_SYSROOT --bundle`.
The sysroot needs both the X11 development headers and the GLX protocol headers.

The worker links the wrapper as a startup dependency to support its static thread-local state.
Each launch uses exactly one engine, recorded in the session's `engine` file.
The default is `mobileglues`. MobileGL uses `mobilegl` for DirectGLES or
`mobilegl-vulkan` for DirectVulkan. Startup errors end the attempt without
changing backends, relaunching the game or substituting software rendering.

DirectVulkan uses the window of an Android AImageReader as its swapchain
target. Each Vulkan swap publishes the hardware buffer and acquire fence to
the Android display layer. The worker retains the AImage until the layer
returns its release fence. The upright flag in byte 3 of the frame header
selects identity orientation for these buffers. GLES blits still use the
vertical mirror. No game frames are mapped for CPU access on the Vulkan path.

## Optional MobileGL backend

Both game backends load the same Android `libMobileGL.so` as the Steam
graphics server from the APK native library directory. The game runs its
own instance through SimpleFPEWrapper. It does not use the Steam server or
the GNU frontend. See [desktop graphics](../desktop/README.md) for the
matching revision and packaging instructions.

The Android host and GNU bridge are a matched pair. Bundle
them together so that existing installations extract the matching asset revision.
