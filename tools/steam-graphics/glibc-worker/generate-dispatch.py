"""Generate type-checked ARM64 EGL/GLES calls from the selected NDK headers."""
import re
from pathlib import Path

PROTOTYPE = re.compile(
    r"^(?:GL_APICALL|EGLAPI|GLAPI)\s+([^;\n]+?)\s*(?:GL_APIENTRY|EGLAPIENTRY|GLAPIENTRY|APIENTRY)\s+"
    r"((?:gl|egl)\w+)\s*\(([^;]*)\);", re.MULTILINE
)
ARGUMENT = re.compile(r"(.+?)([a-zA-Z_]\w*)(?:\s*(\[\d*\]))?$")
HEADERS = ("EGL/egl.h", "EGL/eglext.h", "GLES3/gl32.h", "GLES2/gl2ext.h")
UNFORWARDED = {
    "eglGetProcAddress", "eglCopyBuffers", "eglDebugMessageControlKHR", "eglSetBlobCacheFuncsANDROID",
    "glDebugMessageCallback", "glDebugMessageCallbackKHR", "glDebugMessageCallbackOES",
    "glDebugMessageCallbackAMD",
}


# Draws using client arrays, queries, uploads, flushes and EGL calls stay synchronous.
BATCHED_SCALARS = {
    "glActiveTexture", "glAlphaFunc", "glBegin", "glBindTexture", "glBlendEquation",
    "glBlendEquationSeparate", "glBlendFunc", "glBlendFuncSeparate", "glClear",
    "glClearColor", "glClearDepth", "glClearDepthf", "glClearStencil", "glClientActiveTexture",
    "glColor3f", "glColor4f", "glColor4ub", "glColorMask", "glCullFace",
    "glDepthFunc", "glDepthMask", "glDepthRange", "glDepthRangef", "glDisable",
    "glDisableClientState", "glEnable", "glEnableClientState", "glEnd", "glFrontFace",
    "glFrustum", "glHint", "glLineStipple", "glLineWidth", "glLoadIdentity", "glMatrixMode",
    "glNormal3f", "glOrtho", "glPixelStorei", "glPointSize", "glPolygonMode",
    "glPolygonOffset", "glPopAttrib", "glPopMatrix", "glPushAttrib", "glPushMatrix",
    "glRotatef", "glScalef", "glScissor", "glShadeModel", "glStencilFunc",
    "glStencilMask", "glStencilOp", "glTexCoord2f", "glTexCoord2i", "glTexEnvi",
    "glTexParameteri", "glTranslatef", "glVertex2f", "glVertex2i", "glVertex3f", "glViewport",
}
BATCHED_VECTORS = {
    "glColor3fv": ("GLfloat", 3), "glColor4fv": ("GLfloat", 4),
    "glColor4ubv": ("GLubyte", 4), "glNormal3fv": ("GLfloat", 3),
    "glTexCoord2fv": ("GLfloat", 2), "glTexCoord3fv": ("GLfloat", 3),
    "glTexCoord4fv": ("GLfloat", 4), "glVertex2fv": ("GLfloat", 2),
    "glVertex3fv": ("GLfloat", 3), "glVertex4fv": ("GLfloat", 4),
    "glLoadMatrixf": ("GLfloat", 16), "glLoadMatrixd": ("GLdouble", 16),
    "glMultMatrixf": ("GLfloat", 16), "glMultMatrixd": ("GLdouble", 16),
}
SCALAR_TYPES = {
    "GLenum", "GLuint", "GLint", "GLsizei", "GLfloat", "GLclampf", "GLdouble",
    "GLclampd", "GLboolean", "GLbitfield", "GLbyte", "GLshort", "GLubyte", "GLushort",
}


def commands(include, desktop_headers=None):
    definitions = {}
    headers = [include / file for file in HEADERS]
    if desktop_headers is not None:
        headers.extend(desktop_headers / "GL" / file for file in ("gl.h", "glext.h"))
    for file in headers:
        for result, name, arglist in PROTOTYPE.findall(file.read_text(encoding="utf-8")):
            if name in UNFORWARDED or name in definitions:
                continue
            arguments = []
            arglist = arglist.strip()
            if arglist not in ("", "void"):
                for argument in arglist.split(","):
                    parameter = ARGUMENT.fullmatch(argument.strip())
                    if parameter is None:
                        raise ValueError(f"Unsupported parameter in {name}: {argument}")
                    kind = parameter[1].strip() + (" *" if parameter[3] else "")
                    arguments.append((kind, parameter[2]))
            # Do not move native callback functions across the two libc domains.
            if any("PROC" in kind or kind.startswith("struct _cl_")
                   for kind, _ in arguments):
                continue
            definitions[name] = (result.strip(), arguments)
    return sorted(definitions.items())


def generate(include, output, desktop_headers=None):
    entries = commands(include, desktop_headers)
    if len(entries) < 200:
        raise ValueError("NDK headers did not provide the expected EGL/GLES prototypes")

    enum = ["enum graphics_command {"]
    structures = ['#include "bridge.h"', '#include <EGL/egl.h>', '#include <EGL/eglext.h>',
                  '#include <GLES3/gl32.h>', '#include <GLES2/gl2ext.h>']
    if desktop_headers is not None:
        structures.extend(('#include <GL/gl.h>', '#include <GL/glext.h>'))
    guest = ['#define _GNU_SOURCE', '#include "graphics-arguments.h"', '#include <string.h>', '#include <stdlib.h>', '#include <unistd.h>', '#include <stdio.h>',
             'static struct egl_bridge *active_bridge;', '',
             'static void report_other_thread(const struct egl_bridge *bridge, const char *function) {',
             '    static _Thread_local bool reported;',
             '    if (!bridge->gpu_output || reported) return;',
             '    reported = true;',
             '    fprintf(stderr, "GPU bridge rejected %s on thread %d (owner %d)\\n",',
             '            function, gettid(), bridge->guest_tid);',
             '}', '',
             'void pridroid_egl_attach(struct egl_bridge *bridge) {',
             '    bridge->guest_tid = gettid();',
             '    bridge->guest_tp = (uintptr_t)__builtin_thread_pointer();',
             '    active_bridge = bridge;',
             '}', '',
             '__attribute__((constructor)) static void attach_to_game_launcher(void) {',
             '    const char *address = getenv("PRIDROID_WORKER_BRIDGE");',
             '    if (!address) return;',
             '    struct egl_bridge *bridge = (void *)(uintptr_t)strtoull(address, NULL, 16);',
             '    if (bridge) pridroid_egl_attach(bridge);',
             '}', '',
             'static void flush_graphics(struct egl_bridge *bridge) {',
             '    if (!bridge->batch->count) return;',
             '    bridge->request = PRIDROID_GRAPHICS_BATCH;',
             '    bridge->arguments = bridge->batch;',
             '    bridge->swap(&bridge->gnu, &bridge->android);',
             '}', '',
             'static struct graphics_batch_command *queue_graphics(struct egl_bridge *bridge,',
             '        enum graphics_command command, const void *arguments, size_t size) {',
             '    struct graphics_batch *batch = bridge->batch;',
             '    if (batch->count == GRAPHICS_BATCH_CAPACITY) flush_graphics(bridge);',
             '    struct graphics_batch_command *queued = &batch->commands[batch->count++];',
             '    queued->command = command;',
             '    memcpy(&queued->arguments, arguments, size);',
             '    return queued;',
             '}', '',
             'bool pridroid_egl_present_frame(int width, int height) {',
             '    struct egl_bridge *bridge = active_bridge;',
             '    if (!bridge || !bridge->gpu_output ||',
             '            (uintptr_t)__builtin_thread_pointer() != bridge->guest_tp) return false;',
             '    flush_graphics(bridge);',
             '    struct gpu_frame_request frame = {.width = width, .height = height};',
             '#ifdef PABOX_WEBHELPER',
             '    extern uint32_t web_drawable;',
             '    frame.drawable = web_drawable;',
             '#endif',
             '    bridge->request = PRIDROID_PRESENT_FRAME;',
             '    bridge->arguments = &frame;',
             '    bridge->swap(&bridge->gnu, &bridge->android);',
             '    return frame.presented;',
             '}',
             'EGLBoolean eglCopyBuffers(EGLDisplay dpy, EGLSurface surface, EGLNativePixmapType target) {',
             '    // The X11 presenter passes an XImage. Android cannot use it as a native pixmap.',
             '    (void) dpy; (void) surface; (void) target;',
             '    return EGL_FALSE;',
             '}', '']
    host = ['#define _GNU_SOURCE', '#include "graphics-arguments.h"', '#include "gpu-buffer.h"', '#include <dlfcn.h>',
            '#include <stdio.h>', '#include <stdlib.h>', '#include <string.h>',
            'static void *functions[GRAPHICS_COMMAND_COUNT];',
            'static void *egl_library;',
            'static void *gl_library;',
            'static bool mobile;',
            'static bool mobilegl;',
            'static bool vulkan;',
            'static bool desktop_ready;',
            'static void *(*resolve)(const char *);', '',
            'static void resolve_gl(struct egl_bridge *bridge) {']
    if desktop_headers is not None:
        host.insert(1, '#include "vulkan-window.h"')
    bootstrap = ['bool graphics_resolve(struct egl_bridge *bridge) {',
                 '    const char *wrapper = getenv("PABOX_SFPEW");',
                 '    const char *backend = getenv("SFPEW_EGL");',
                 '    mobile = wrapper && *wrapper;',
                 '    const char *choice = getenv("PABOX_RENDERER");',
                 '    mobilegl = mobile && choice && strcmp(choice, "mobilegl") == 0;',
                 '    const char *type = getenv("MOBILEGL_BACKEND_TYPE");',
                 '    vulkan = mobilegl && type && strcmp(type, "DirectVulkan") == 0;',
                 '    if (mobile && (!backend || !*backend)) return false;',
                 '    egl_library = dlopen(mobile ? backend : "libEGL.so", RTLD_NOW | RTLD_LOCAL);',
                 '    gl_library = dlopen(mobile ? wrapper : "libGLESv2.so", RTLD_NOW | RTLD_LOCAL);',
                 '    if (mobile && (!egl_library || !gl_library)) {',
                 '        fprintf(stderr, "Could not load the selected renderer and SimpleFPEWrapper: %s\\n", dlerror());',
                 '        return false;',
                 '    }',
                 '    resolve = mobile ? dlsym(gl_library, "eglGetProcAddress") : (void *)eglGetProcAddress;',
                 '    if (mobile && !resolve) return false;']
    lookup = ['__eglMustCastToProperFunctionPointerType eglGetProcAddress(const char *name) {',
              '    if (!active_bridge || !name) return NULL;',
              '    if (strcmp(name, "eglGetProcAddress") == 0) return (__eglMustCastToProperFunctionPointerType) eglGetProcAddress;']
    cases = ['static bool dispatch_command(struct egl_bridge *bridge) {',
             '    if (bridge->request < 0 || bridge->request >= GRAPHICS_COMMAND_COUNT ||',
             '            !bridge->available[bridge->request]) return false;',
             '    switch (bridge->request) {']
    for name, (result, args) in entries:
        entry = f"COMMAND_{name}"
        enum += [f"    {entry},"]
        structures += [f"struct arguments_{name} {{"]
        structures += [f"    {kind} {arg};" for kind, arg in args]
        if result != "void":
            structures += [f"    {result} value_out;"]
        elif not args:
            structures += ["    unsigned char unused;"]
        structures += ["};"]
        argument_list = ", ".join(f"{kind} {arg}" for kind, arg in args) or "void"
        initializer = ", ".join(f".{arg} = {arg}" for _, arg in args) or "0"
        guest += [f"{result} {name}({argument_list}) {{",
                  "    struct egl_bridge *bridge = active_bridge;",
                  f"    if (!bridge || !bridge->available[{entry}])"
                  + (" return;" if result == "void" else f" return ({result}) 0;"),
                  "    if ((uintptr_t)__builtin_thread_pointer() != bridge->guest_tp) {",
                  f'        report_other_thread(bridge, "{name}");',
                  "        return;" if result == "void" else f"        return ({result}) 0;",
                  "    }",
                  f"    struct arguments_{name} args = {{{initializer}}};"]
        if name in BATCHED_SCALARS:
            if result != "void" or any(kind not in SCALAR_TYPES for kind, _ in args):
                raise ValueError(f"Non-scalar queued command: {name}")
            guest += [f"    queue_graphics(bridge, {entry}, &args, sizeof(args));",
                      "}", ""]
        else:
            if name in BATCHED_VECTORS:
                element, count = BATCHED_VECTORS[name]
                if result != "void" or len(args) != 1 or args[0][0].replace(" ", "") != f"const{element}*":
                    raise ValueError(f"Unexpected vector signature: {name}")
                pointer = args[0][1]
                guest += [f"    if ({pointer}) {{",
                          f"        struct graphics_batch_command *queued = queue_graphics(bridge, {entry}, &args, sizeof(args));",
                          f"        memcpy(queued->arguments.{name}.values, {pointer}, sizeof(queued->arguments.{name}.values));",
                          f"        queued->arguments.{name}.arguments.{pointer} = queued->arguments.{name}.values;",
                          "        return;", "    }"]
            guest += ["    flush_graphics(bridge);",
                      f"    bridge->request = {entry};",
                      "    bridge->arguments = &args;",
                      "    bridge->swap(&bridge->gnu, &bridge->android);"]
            if result != "void":
                guest += ["    return args.value_out;"]
            guest += ["}", ""]
        supplied = ", ".join(f"args->{arg}" for _, arg in args)
        assignment = "args->value_out = " if result != "void" else ""
        cases += [f"    case {entry}: {{",
                  f"        {result} (*function)({argument_list}) = functions[{entry}];"]
        if args or result != "void":
            cases += [f"        struct arguments_{name} *args = bridge->arguments;"]
        if name == "eglChooseConfig":
            cases += ["        // DirectVulkan uses a window. GLES uses Android pbuffers.",
                      "        EGLint pbuffer_attrs[129];",
                      "        const EGLint *attrs = args->attrib_list;",
                      "        if (attrs) {",
                      "            unsigned int i = 0;",
                      "            while (i < 128 && attrs[i] != EGL_NONE) {",
                      "                pbuffer_attrs[i] = attrs[i];",
                      "                pbuffer_attrs[i + 1] = attrs[i] == EGL_SURFACE_TYPE",
                      "                    ? (vulkan ? EGL_WINDOW_BIT : EGL_PBUFFER_BIT) : attrs[i + 1];",
                      "                i += 2;",
                      "            }",
                      "            if (attrs[i] == EGL_NONE) {",
                      "                pbuffer_attrs[i] = EGL_NONE;",
                      "                attrs = pbuffer_attrs;",
                      "            }",
                      "        }"]
            supplied = supplied.replace("args->attrib_list", "attrs")
        if name == "eglMakeCurrent":
            cases += [
                "        if (eglGetCurrentContext() != args->ctx || eglGetCurrentDisplay() != args->dpy)",
                "            clear_gpu_buffer_pool();",
            ]
        elif name == "eglDestroyContext":
            cases += [
                "        if (eglGetCurrentContext() == args->ctx && eglGetCurrentDisplay() == args->dpy)",
                "            clear_gpu_buffer_pool();",
            ]
        elif name == "eglTerminate":
            cases += [
                "        if (eglGetCurrentDisplay() == args->dpy) clear_gpu_buffer_pool();",
            ]
        if desktop_headers is not None and name == "eglCreatePbufferSurface":
            cases += [
                "        if (vulkan) {",
                "            args->value_out = vulkan_window(args->dpy, args->config, args->attrib_list,",
                "                    (PFNEGLCREATEWINDOWSURFACEPROC)functions[COMMAND_eglCreateWindowSurface],",
                "                    (PFNEGLSWAPBUFFERSPROC)functions[COMMAND_eglSwapBuffers]);",
                "            return true;",
                "        }",
            ]
        cases += [f"        {assignment}function({supplied});"]
        if desktop_headers is not None:
            lifecycle = {
                "eglMakeCurrent": "vulkan_current(args->draw)",
                "eglDestroySurface": "vulkan_destroy(args->dpy, args->surface)",
                "eglTerminate": "vulkan_destroy(args->dpy, EGL_NO_SURFACE)",
            }
            if name in lifecycle:
                cases += [f"        if (vulkan && args->value_out) {lifecycle[name]};"]
        if name == "eglMakeCurrent":
            cases.extend([
                "        if (mobile && args->value_out && args->ctx != EGL_NO_CONTEXT && !desktop_ready) {",
                '            const char *renderer = vulkan ? NULL : (const char *)glGetString(GL_RENDERER);',
                '            int (*angle_in_use)(void) = dlsym(egl_library, "mg_angle_in_use");',
                '            if (!vulkan && (!renderer || (!mobilegl && (!angle_in_use || angle_in_use())) || strcasestr(renderer, "ANGLE"))) {',
                '                fprintf(stderr, "GPU output requires the native driver with ANGLE disabled\\n");',
                "                args->value_out = EGL_FALSE;",
                "                return true;",
                "            }",
                "            resolve_gl(bridge);",
                "            const GLubyte *(*get_version)(GLenum) = functions[COMMAND_glGetString];",
                "            const char *version = get_version ? (const char *)get_version(GL_VERSION) : NULL;",
                '            if (!version || !strstr(version, mobilegl ? "MobileGL " : "MobileGlues") ||',
                '                    (mobilegl && !vulkan && !strstr(version, "Direct (GLES)")) ||',
                '                    (!strstr(version, "SFPEW") && !strstr(version, "Simple FPE Wrapper"))) {',
                '                fprintf(stderr, "Desktop GL compatibility dispatch unavailable: %s\\n",',
                '                        version ? version : "no GL version");',
                "                args->value_out = EGL_FALSE;",
                "                return true;",
                "            }",
                "            if (vulkan) {",
                "                renderer = (const char *)get_version(GL_RENDERER);",
                '                if (!renderer || !strstr(version, "Direct (Vulkan)")) {',
                '                    fprintf(stderr, "MobileGL Vulkan renderer unavailable\\n");',
                "                    args->value_out = EGL_FALSE;",
                "                    return true;",
                "                }",
                "            }",
                "            desktop_ready = true;",
                '            fprintf(stderr, "%s + SimpleFPEWrapper active; ANGLE disabled; GPU: %s\\n", mobilegl ? "MobileGL" : "MobileGlues", renderer);',
                "        }",
            ])
        cases += ["        return true;", "    }"]
        if name.startswith("egl"):
            bootstrap.extend([
                f'    functions[{entry}] = mobile ? resolve("{name}") : NULL;',
                f'    if (!functions[{entry}] && egl_library) functions[{entry}] = dlsym(egl_library, "{name}");',
                f'    if (!functions[{entry}] && !mobile) functions[{entry}] = resolve("{name}");',
                f'    bridge->available[{entry}] = functions[{entry}] != NULL;',
            ])
        else:
            host.extend([
                f'    functions[{entry}] = !mobile && gl_library ? dlsym(gl_library, "{name}") : NULL;',
                f'    if (!functions[{entry}]) functions[{entry}] = resolve("{name}");',
                f'    bridge->available[{entry}] = functions[{entry}] != NULL;',
            ])
        lookup += [f'    if (active_bridge->available[{entry}] && strcmp(name, "{name}") == 0)'
                   f' return (__eglMustCastToProperFunctionPointerType) {name};']
    structures += ["union graphics_batch_arguments {"]
    for name, _ in entries:
        if name in BATCHED_SCALARS:
            structures += [f"    struct arguments_{name} {name};"]
        elif name in BATCHED_VECTORS:
            element, count = BATCHED_VECTORS[name]
            structures += ["    struct {", f"        struct arguments_{name} arguments;",
                           f"        {element} values[{count}];", f"    }} {name};"]
    structures += ["};", "struct graphics_batch_command {",
                   "    enum graphics_command command;", "    union graphics_batch_arguments arguments;",
                   "};", "enum { GRAPHICS_BATCH_CAPACITY = 128 };",
                   "struct graphics_batch {", "    unsigned int count;",
                   "    struct graphics_batch_command commands[GRAPHICS_BATCH_CAPACITY];", "};"]
    enum += ["    GRAPHICS_COMMAND_COUNT", "};"]
    host += ["}"] + bootstrap + ["    if (!mobile) resolve_gl(bridge);", "    return true;", "}"]
    cases += ["    default:", "        return false;", "    }", "}"]
    cases += ["", "bool graphics_dispatch(struct egl_bridge *bridge) {",
              "    if (bridge->request != PRIDROID_GRAPHICS_BATCH) return dispatch_command(bridge);",
              "    struct graphics_batch *batch = bridge->arguments;",
              "    for (unsigned int i = 0; i < batch->count; ++i) {",
              "        bridge->request = batch->commands[i].command;",
              "        bridge->arguments = &batch->commands[i].arguments;",
              "        if (!dispatch_command(bridge)) return false;",
              "    }",
              "    batch->count = 0;",
              "    bridge->request = PRIDROID_GRAPHICS_BATCH;",
              "    bridge->arguments = batch;",
              "    return true;", "}"]
    lookup += ["    return NULL;", "}"]
    for file, lines in (
        ("graphics-commands.h", enum), ("graphics-arguments.h", structures),
        ("graphics-guest.c", guest + lookup), ("graphics-android.c", host + cases)
    ):
        (output / file).write_text("\n".join(lines) + "\n", encoding="utf-8")
