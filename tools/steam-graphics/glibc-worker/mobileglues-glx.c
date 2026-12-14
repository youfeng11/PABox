#define GL_GLEXT_PROTOTYPES 1
#include <EGL/egl.h>
#ifdef PABOX_WEBHELPER
#include <GLES3/gl32.h>
#else
#include <GL/gl.h>
#endif
#include <GL/glxtokens.h>
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

enum { GLX_SWAP_INTERVAL_EXT = 0x20F1, GLX_MAX_SWAP_INTERVAL_EXT = 0x20F2 };

typedef XID GLXDrawable;
typedef void (*GLXProc)(void);

struct glx_context {
    EGLContext context;
    EGLSurface surface;
    Display *display;
    GLXDrawable drawable;
    unsigned int width;
    unsigned int height;
#ifdef PABOX_WEBHELPER
    XImage *image;
    GC gc;
    Display *image_display;
    Window image_window;
#else
    unsigned int swaps;
#endif
};

struct glx_config {
    int screen;
};

typedef struct glx_context *GLXContext;
typedef struct glx_config *GLXFBConfig;

extern bool pridroid_egl_present_frame(int width, int height);

static EGLDisplay egl_display = EGL_NO_DISPLAY;
static EGLConfig egl_config;
static GLXContext current;
static struct glx_config config;
#ifdef PABOX_WEBHELPER
static void release_window(GLXContext ctx);
#else
static bool frame_presented;
static unsigned int missed_frames;
#endif
static int swap_interval = 1;

static bool initialize_display(void) {
    if (egl_display != EGL_NO_DISPLAY) return true;
    const EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display == EGL_NO_DISPLAY || !eglInitialize(display, NULL, NULL)) return false;
    const EGLint attributes[] = {
        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 24, EGL_STENCIL_SIZE, 8, EGL_NONE,
    };
    EGLint count = 0;
    if (!eglBindAPI(EGL_OPENGL_ES_API) ||
            !eglChooseConfig(display, attributes, &egl_config, 1, &count) || count < 1) {
        eglTerminate(display);
        return false;
    }
    egl_display = display;
    return true;
}

static XVisualInfo *default_visual(Display *display, int screen) {
    if (!display || screen < 0 || screen >= XScreenCount(display)) return NULL;
    XVisualInfo match = {.screen = screen, .visualid = XVisualIDFromVisual(XDefaultVisual(display, screen))};
    int count = 0;
    return XGetVisualInfo(display, VisualScreenMask | VisualIDMask, &match, &count);
}

static bool drawable_size(Display *display, GLXDrawable drawable, unsigned int *width, unsigned int *height) {
    Window root;
    int x, y;
    unsigned int border, depth;
    return XGetGeometry(display, drawable, &root, &x, &y, width, height, &border, &depth) &&
#ifdef PABOX_WEBHELPER
            *width && *height;
#else
            *width > 1 && *height > 1;
#endif
}

static bool make_surface_current(GLXContext context, Display *display, GLXDrawable drawable,
                                 unsigned int width, unsigned int height) {
    const bool reuse = context->surface != EGL_NO_SURFACE &&
            context->width == width && context->height == height;
    EGLSurface surface = context->surface;
    if (!reuse) {
        const EGLint attributes[] = {EGL_WIDTH, (EGLint)width, EGL_HEIGHT, (EGLint)height, EGL_NONE};
        surface = eglCreatePbufferSurface(egl_display, egl_config, attributes);
        if (surface == EGL_NO_SURFACE) return false;
    }
    if (!eglMakeCurrent(egl_display, surface, surface, context->context)) {
        if (!reuse) eglDestroySurface(egl_display, surface);
        return false;
    }
    if (!reuse && context->surface != EGL_NO_SURFACE) eglDestroySurface(egl_display, context->surface);
    context->display = display;
    context->drawable = drawable;
    context->surface = surface;
    context->width = width;
    context->height = height;
    current = context;
    return true;
}

Bool glXQueryExtension(Display *display, int *error_base, int *event_base) {
    if (error_base) *error_base = 0;
    if (event_base) *event_base = 0;
    return display != NULL;
}

Bool glXQueryVersion(Display *display, int *major, int *minor) {
    if (!display) return False;
    if (major) *major = 1;
    if (minor) *minor = 4;
    return True;
}

const char *glXQueryExtensionsString(Display *display, int screen) {
    if (!display || screen < 0 || screen >= XScreenCount(display)) return "";
#ifdef PABOX_WEBHELPER
    return "GLX_ARB_get_proc_address GLX_ARB_create_context GLX_ARB_create_context_profile "
           "GLX_EXT_create_context_es_profile GLX_EXT_create_context_es2_profile GLX_EXT_swap_control";
#else
    return "GLX_ARB_get_proc_address GLX_ARB_create_context GLX_ARB_create_context_profile GLX_EXT_swap_control";
#endif
}

XVisualInfo *glXChooseVisual(Display *display, int screen, int *attributes) {
    (void)attributes;
    return default_visual(display, screen);
}

static int visual_config(int attribute, int *value) {
    if (!value) return GLX_BAD_VALUE;
    switch (attribute) {
    case GLX_USE_GL:
    case GLX_RGBA:
    case GLX_DOUBLEBUFFER:
    case GLX_X_RENDERABLE:
        *value = True;
        break;
    case GLX_STEREO:
    case GLX_AUX_BUFFERS:
    case GLX_SAMPLE_BUFFERS_SGIS:
    case GLX_SAMPLES_SGIS:
    case GLX_LEVEL:
    case GLX_ACCUM_RED_SIZE:
    case GLX_ACCUM_GREEN_SIZE:
    case GLX_ACCUM_BLUE_SIZE:
    case GLX_ACCUM_ALPHA_SIZE:
        *value = 0;
        break;
    case GLX_RED_SIZE:
    case GLX_GREEN_SIZE:
    case GLX_BLUE_SIZE:
    case GLX_ALPHA_SIZE:
    case GLX_STENCIL_SIZE:
        *value = 8;
        break;
    case GLX_DEPTH_SIZE:
        *value = 24;
        break;
    case GLX_BUFFER_SIZE:
        *value = 32;
        break;
    case GLX_X_VISUAL_TYPE:
        *value = GLX_TRUE_COLOR;
        break;
    case GLX_CONFIG_CAVEAT:
    case GLX_TRANSPARENT_TYPE:
        *value = GLX_NONE;
        break;
    case GLX_DRAWABLE_TYPE:
#ifdef PABOX_WEBHELPER
        *value = GLX_WINDOW_BIT | GLX_PBUFFER_BIT;
#else
        *value = GLX_WINDOW_BIT;
#endif
        break;
    case GLX_RENDER_TYPE:
        *value = GLX_RGBA_BIT;
        break;
    case GLX_FBCONFIG_ID:
        *value = 1;
        break;
    default:
        return GLX_BAD_ATTRIBUTE;
    }
    return 0;
}

int glXGetConfig(Display *display, XVisualInfo *visual, int attribute, int *value) {
    if (!display || !visual) return GLX_BAD_VISUAL;
    if (attribute == GLX_VISUAL_ID && value) {
        *value = (int)visual->visualid;
        return 0;
    }
    return visual_config(attribute, value);
}

GLXFBConfig *glXChooseFBConfig(Display *display, int screen, const int *attributes, int *count) {
    if (!count) return NULL;
    *count = 0;
    if (!display || screen < 0 || screen >= XScreenCount(display)) return NULL;
    if (attributes) {
        for (const int *pair = attributes; pair[0] != None; pair += 2) {
            const int attribute = pair[0];
            const int requested = pair[1];
            int provided;
            if (requested == (int)GLX_DONT_CARE || visual_config(attribute, &provided) != 0) continue;
            switch (attribute) {
            case GLX_BUFFER_SIZE:
            case GLX_RED_SIZE:
            case GLX_GREEN_SIZE:
            case GLX_BLUE_SIZE:
            case GLX_ALPHA_SIZE:
            case GLX_DEPTH_SIZE:
            case GLX_STENCIL_SIZE:
            case GLX_SAMPLE_BUFFERS_SGIS:
            case GLX_SAMPLES_SGIS:
                if (requested > provided) return NULL;
                break;
            default:
                break;
            }
        }
    }
    GLXFBConfig *result = malloc(sizeof(*result));
    if (!result) return NULL;
    config.screen = screen;
    result[0] = &config;
    *count = 1;
    return result;
}

XVisualInfo *glXGetVisualFromFBConfig(Display *display, GLXFBConfig selected) {
    return selected ? default_visual(display, selected->screen) : NULL;
}

int glXGetFBConfigAttrib(Display *display, GLXFBConfig selected, int attribute, int *value) {
    if (!display || !selected) return GLX_BAD_VISUAL;
    if (attribute == GLX_VISUAL_ID && value) {
        *value = (int)XVisualIDFromVisual(XDefaultVisual(display, selected->screen));
        return 0;
    }
    return visual_config(attribute, value);
}

static GLXContext create_context(GLXContext share) {
    if (!initialize_display()) return NULL;
    GLXContext context = calloc(1, sizeof(*context));
    if (!context) return NULL;
    const EGLint attributes[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    context->context = eglCreateContext(egl_display, egl_config,
                                         share ? share->context : EGL_NO_CONTEXT, attributes);
    if (context->context == EGL_NO_CONTEXT) {
        free(context);
        return NULL;
    }
    return context;
}

GLXContext glXCreateContext(Display *display, XVisualInfo *visual, GLXContext share, Bool direct) {
    (void)direct;
    return display && visual ? create_context(share) : NULL;
}

GLXContext glXCreateContextAttribsARB(Display *display, GLXFBConfig selected, GLXContext share,
                                     Bool direct, const int *attributes) {
    (void)attributes;
    (void)direct;
    return display && selected ? create_context(share) : NULL;
}

GLXContext glXCreateNewContext(Display *display, GLXFBConfig selected, int render_type,
                               GLXContext share, Bool direct) {
    (void)direct;
    return display && selected && render_type == GLX_RGBA_TYPE ? create_context(share) : NULL;
}

Bool glXMakeCurrent(Display *display, GLXDrawable drawable, GLXContext context) {
    if (!context) {
        if (egl_display != EGL_NO_DISPLAY &&
                !eglMakeCurrent(egl_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)) return False;
        current = NULL;
        return True;
    }
    unsigned int width, height;
    return drawable_size(display, drawable, &width, &height) &&
            make_surface_current(context, display, drawable, width, height);
}

Bool glXMakeContextCurrent(Display *display, GLXDrawable draw, GLXDrawable read, GLXContext context) {
    return draw == read && glXMakeCurrent(display, draw, context);
}

void glXDestroyContext(Display *display, GLXContext context) {
    if (!context) return;
    if (current == context) glXMakeCurrent(display, None, NULL);
    if (context->surface != EGL_NO_SURFACE) eglDestroySurface(egl_display, context->surface);
    eglDestroyContext(egl_display, context->context);
#ifdef PABOX_WEBHELPER
    release_window(context);
#endif
    free(context);
}

Display *glXGetCurrentDisplay(void) { return current ? current->display : NULL; }
GLXContext glXGetCurrentContext(void) { return current; }
GLXDrawable glXGetCurrentDrawable(void) { return current ? current->drawable : None; }
GLXDrawable glXGetCurrentReadDrawable(void) { return glXGetCurrentDrawable(); }
Bool glXIsDirect(Display *display, GLXContext context) { return display && context; }

void glXSwapIntervalEXT(Display *display, GLXDrawable drawable, int interval) {
    if (display && drawable) swap_interval = interval;
}

int glXSwapIntervalMESA(unsigned int interval) {
    swap_interval = (int)interval;
    return 0;
}

int glXGetSwapIntervalMESA(void) { return swap_interval; }
int glXSwapIntervalSGI(int interval) { return glXSwapIntervalMESA((unsigned int)interval); }

void glXQueryDrawable(Display *display, GLXDrawable drawable, int attribute, unsigned int *value) {
    if (!value) return;
    unsigned int width = 0, height = 0;
    switch (attribute) {
    case GLX_SWAP_INTERVAL_EXT: *value = (unsigned int)swap_interval; break;
    case GLX_MAX_SWAP_INTERVAL_EXT: *value = 1; break;
    case GLX_FBCONFIG_ID: *value = 1; break;
    case GLX_WIDTH:
    case GLX_HEIGHT:
        drawable_size(display, drawable, &width, &height);
        *value = attribute == GLX_WIDTH ? width : height;
        break;
    default: *value = 0; break;
    }
}

#ifdef PABOX_WEBHELPER
#include "../desktop/x11-readback.h"
#include "../desktop/webhelper-glx.h"
#else
void glXSwapBuffers(Display *display, GLXDrawable drawable) {
    if (!current || current->display != display || current->drawable != drawable) return;
    if (++current->swaps % 32 == 0) {
        unsigned int width, height;
        if (drawable_size(display, drawable, &width, &height) &&
                (width != current->width || height != current->height) &&
                !make_surface_current(current, display, drawable, width, height)) return;
    }

    // SFPEW flushes deferred compatibility draws before handing pixels to the Android presenter.
    glFlush();
    GLint read_framebuffer = 0;
    glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &read_framebuffer);
    if (read_framebuffer) glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    const bool presented = pridroid_egl_present_frame((int)current->width, (int)current->height);
    if (read_framebuffer) glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)read_framebuffer);
    if (presented) {
        frame_presented = true;
        missed_frames = 0;
    } else if (++missed_frames >= (frame_presented ? 8u : 90u)) {
        fprintf(stderr, "MobileGlues GLX did not deliver a frame to Android\n");
        exit(9);
    }
}

#endif

GLXProc glXGetProcAddressARB(const GLubyte *name);

GLXProc glXGetProcAddress(const GLubyte *name) {
    if (!name) return NULL;
    const char *symbol = (const char *)name;
#define GLX_ENTRY(fn) if (strcmp(symbol, #fn) == 0) return (GLXProc)fn
    GLX_ENTRY(glXGetProcAddress);
    GLX_ENTRY(glXGetProcAddressARB);
    GLX_ENTRY(glXQueryExtension);
    GLX_ENTRY(glXQueryVersion);
    GLX_ENTRY(glXQueryExtensionsString);
    GLX_ENTRY(glXChooseVisual);
    GLX_ENTRY(glXGetConfig);
    GLX_ENTRY(glXChooseFBConfig);
    GLX_ENTRY(glXGetVisualFromFBConfig);
    GLX_ENTRY(glXGetFBConfigAttrib);
    GLX_ENTRY(glXCreateContext);
    GLX_ENTRY(glXCreateNewContext);
    GLX_ENTRY(glXCreateContextAttribsARB);
    GLX_ENTRY(glXMakeCurrent);
    GLX_ENTRY(glXMakeContextCurrent);
    GLX_ENTRY(glXDestroyContext);
    GLX_ENTRY(glXGetCurrentDisplay);
    GLX_ENTRY(glXGetCurrentContext);
    GLX_ENTRY(glXGetCurrentDrawable);
    GLX_ENTRY(glXGetCurrentReadDrawable);
    GLX_ENTRY(glXIsDirect);
    GLX_ENTRY(glXSwapBuffers);
    GLX_ENTRY(glXQueryDrawable);
    GLX_ENTRY(glXSwapIntervalEXT);
    GLX_ENTRY(glXSwapIntervalSGI);
    GLX_ENTRY(glXSwapIntervalMESA);
    GLX_ENTRY(glXGetSwapIntervalMESA);
#ifdef PABOX_WEBHELPER
    GLX_ENTRY(glXGetClientString);
    GLX_ENTRY(glXQueryServerString);
    GLX_ENTRY(glXWaitX);
    GLX_ENTRY(glXWaitGL);
    GLX_ENTRY(glXGetFBConfigs);
    GLX_ENTRY(glXCreateWindow);
    GLX_ENTRY(glXDestroyWindow);
    GLX_ENTRY(glXCreatePbuffer);
    GLX_ENTRY(glXDestroyPbuffer);
    GLX_ENTRY(glXCreatePixmap);
    GLX_ENTRY(glXDestroyPixmap);
#endif
#undef GLX_ENTRY
    return eglGetProcAddress(symbol);
}

GLXProc glXGetProcAddressARB(const GLubyte *name) { return glXGetProcAddress(name); }
