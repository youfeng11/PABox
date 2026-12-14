#pragma once

static unsigned bgra(unsigned c) {
    return (c & 0xff00ff00u) | ((c & 255) << 16) | ((c >> 16) & 255);
}

static void present_x11(Display *x, Window window, GC gc, XImage *im) {
    unsigned *data = (unsigned *)im->data;
    GLint pack = 0, read = 0, alignment = 4, row = 0, pixels = 0, rows = 0;
    glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &pack);
    glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &read);
    glGetIntegerv(GL_PACK_ALIGNMENT, &alignment);
    glGetIntegerv(GL_PACK_ROW_LENGTH, &row);
    glGetIntegerv(GL_PACK_SKIP_PIXELS, &pixels);
    glGetIntegerv(GL_PACK_SKIP_ROWS, &rows);
    glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    glPixelStorei(GL_PACK_ALIGNMENT, 4);
    glPixelStorei(GL_PACK_ROW_LENGTH, 0);
    glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
    glPixelStorei(GL_PACK_SKIP_ROWS, 0);
    glReadPixels(0, 0, im->width, im->height, GL_RGBA, GL_UNSIGNED_BYTE, data);
    glPixelStorei(GL_PACK_SKIP_ROWS, rows);
    glPixelStorei(GL_PACK_SKIP_PIXELS, pixels);
    glPixelStorei(GL_PACK_ROW_LENGTH, row);
    glPixelStorei(GL_PACK_ALIGNMENT, alignment);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, read);
    glBindBuffer(GL_PIXEL_PACK_BUFFER, pack);
    for (int y = 0; y < (im->height + 1) / 2; ++y) {
        unsigned *lo = data + y * im->width;
        unsigned *hi = data + (im->height - y - 1) * im->width;
        for (int x = 0; x < im->width; ++x) {
            unsigned t = bgra(lo[x]);
            lo[x] = bgra(hi[x]);
            hi[x] = t;
        }
    }
    XPutImage(x, window, gc, im, 0, 0, 0, 0, im->width, im->height);
    XFlush(x);
}
