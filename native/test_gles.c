#include "test_graphics.h"
#undef NDEBUG
#include <assert.h>

static TestGL *state(unsigned cap) {
    assert(cap == 0x8DB9);
    TestGL *ctx = eglGetCurrentContext();
    assert(ctx);
    return ctx;
}

const unsigned char *glGetString(unsigned name) {
    TestGL *ctx = eglGetCurrentContext();
    assert(name == GL_EXTENSIONS && ctx);
    return (const unsigned char *)ctx->extensions;
}
unsigned char glIsEnabled(unsigned cap) { return state(cap)->enabled; }
void glDisable(unsigned cap) {
    TestGL *ctx = state(cap);
    assert(ctx->enabled);
    ctx->enabled = 0;
    ++ctx->disables;
}
void glEnable(unsigned cap) {
    TestGL *ctx = state(cap);
    assert(!ctx->enabled);
    ctx->enabled = 1;
    ++ctx->enables;
}
