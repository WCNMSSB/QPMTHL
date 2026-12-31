#ifndef QPH_PREVIEW_XR_H
#define QPH_PREVIEW_XR_H
#include "preview.h"
typedef struct {
    XrInstance instance;
    XrSession session;
    int64_t id;
    bool local_floor;
} PreviewHost;
bool preview_loop(PreviewHost *host);
void preview_log(const char *label,int result);
int64_t preview_clock(void);
void preview_wait(void);
bool preview_time(XrInstance instance,int64_t *ns,XrTime *xr);
#endif
