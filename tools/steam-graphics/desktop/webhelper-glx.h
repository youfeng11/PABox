// ANGLE's GLX frontend requests an ES profile and a 1x1 initialization
// pbuffer. XIDs provide dimensions only. EGL renders to native pbuffers.
uint32_t web_drawable;

static void release_window(GLXContext ctx) {
    if (ctx->image) XDestroyImage(ctx->image);
    if (ctx->gc) XFreeGC(ctx->image_display, ctx->gc);
    ctx->image = NULL;
    ctx->gc = NULL;
}

void glXSwapBuffers(Display *display, GLXDrawable drawable) {
    if (!current || current->display != display || current->drawable != drawable) return;
    unsigned width, height;
    if (!drawable_size(display, drawable, &width, &height)) return;
    if (width != current->width || height != current->height) {
        if (!make_surface_current(current, display, drawable, width, height)) return;
        // The old frame belonged to the previous size. Wait for the next draw.
        return;
    }
    // The worker blits the default read framebuffer, never an ANGLE render target.
    GLint read = 0;
    glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &read);
    if (read) glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    web_drawable = (uint32_t)drawable;
    bool direct = pridroid_egl_present_frame((int)width, (int)height);
    if (read) glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint)read);
    if (direct) {
        if (current->image) release_window(current);
        return;
    }
    if (!current->image || current->image_display != display || current->image_window != drawable ||
        current->image->width != (int)width || current->image->height != (int)height) {
        release_window(current);
        XWindowAttributes a;
        if (!XGetWindowAttributes(display, drawable, &a) || (a.depth != 24 && a.depth != 32)) return;
        XImage *im = XCreateImage(display, a.visual, a.depth, ZPixmap, 0, NULL, width, height, 32, 0);
        if (!im) return;
        current->image = im;
        current->image_display = display;
        current->image_window = drawable;
        current->gc = XCreateGC(display, drawable, 0, NULL);
        im->data = calloc(height, im->bytes_per_line);
        if (im->bytes_per_line != (int)width * 4 || !im->data || !current->gc) {
            release_window(current);
            return;
        }
    }
    present_x11(display, drawable, current->gc, current->image);
}

const char *glXGetClientString(Display *d, int name) {
    if (name == GLX_EXTENSIONS) return glXQueryExtensionsString(d, 0);
    return name == GLX_VERSION ? "1.4" : "PABox";
}
const char *glXQueryServerString(Display *d, int screen, int name) {
    if (name == GLX_EXTENSIONS) return glXQueryExtensionsString(d, screen);
    return glXGetClientString(d, name);
}
void glXWaitX(void) { if (current) XSync(current->display, False); }
void glXWaitGL(void) { glFinish(); }
GLXFBConfig *glXGetFBConfigs(Display *d, int screen, int *count) {
    return glXChooseFBConfig(d, screen, NULL, count);
}
GLXDrawable glXCreateWindow(Display *d, GLXFBConfig cfg, Window w, const int *attrs) {
    (void)attrs;
    return d && cfg ? w : None;
}
void glXDestroyWindow(Display *d, GLXDrawable w) {
    if (current && current->image_display == d && current->image_window == w) release_window(current);
}
GLXDrawable glXCreatePbuffer(Display *d, GLXFBConfig cfg, const int *attrs) {
    int width = 0, height = 0;
    for (const int *p = attrs; p && *p; p += 2) {
        if (*p == GLX_PBUFFER_WIDTH) width = p[1];
        if (*p == GLX_PBUFFER_HEIGHT) height = p[1];
    }
    if (!d || !cfg || width <= 0 || height <= 0 || width > 16384 || height > 16384) return None;
    return XCreateSimpleWindow(d, RootWindow(d, cfg->screen), 0, 0, width, height, 0, 0, 0);
}
void glXDestroyPbuffer(Display *d, GLXDrawable w) {
    if (d && w) XDestroyWindow(d, w);
}
// ANGLE resolves these core symbols even though we do not advertise pixmap support.
GLXDrawable glXCreatePixmap(Display *d, GLXFBConfig cfg, Pixmap pixmap, const int *attrs) {
    (void)d; (void)cfg; (void)pixmap; (void)attrs;
    return None;
}
void glXDestroyPixmap(Display *d, GLXDrawable pixmap) {
    (void)d; (void)pixmap;
}
