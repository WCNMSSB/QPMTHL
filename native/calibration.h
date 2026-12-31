/* Shared by the APK's Android driver and the host-only OpenXR contract test. */
#ifndef QPH_CALIBRATION_H
#define QPH_CALIBRATION_H
#include <stdbool.h>
#include <stdint.h>
#include "openxr/openxr.h"

enum { FRONT, FOOT, CURSOR, SURFACE_COUNT };
enum { DOWN=0, UP=1, MOVE=2, CANCEL=3, HOVER=7, LEAVE=10 }; /* MotionEvent */
typedef struct {
    XrSwapchain chain;
    int width, height, revision;
    bool visible;
} CalSurface;

typedef struct CalHost {
    XrInstance instance;
    XrSession session;
    XrSystemId system;
    bool local_floor;
    CalSurface surface[SURFACE_COUNT];
    void *driver;
    // Optional V1 source, invalidated before focus loss, recentering and teardown.
    void (*head_source)(struct CalHost *,XrSpace view,XrSpace floor,bool active,bool reset,XrTime validAfter);
} CalHost;

bool cal_run(CalHost *host);
void cal_log(const char *event, int result);
int64_t cal_millis(void);
void cal_idle(void);
bool cal_cancelled(CalHost *host);
bool cal_ready(CalHost *host);
bool cal_render(CalHost *host);
bool cal_pointer(CalHost *host, int revision, int action, float u, float v);
bool cal_pitch(CalHost *host, double degrees);
#endif
