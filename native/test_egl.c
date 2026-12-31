#include "test_graphics.h"

static _Thread_local TestGL *current;
void set_test_context(TestGL *state) { current = state; }
EGLContext eglGetCurrentContext(void) { return current; }
