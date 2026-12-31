#ifndef QPH_PREVIEW_H
#define QPH_PREVIEW_H
#include <stdbool.h>
#include <stdint.h>
#include <stddef.h>
#include "openxr/openxr.h"

/* Swift 2.0.5 IL2CPP P/Invoke structures, not the managed object layout. */
typedef struct {
    int64_t timestamp;
    double x,y,z,rw,rx,ry,rz;
    uint8_t type,confidence;
    uint32_t error;
    double plane_height;
    uint8_t plane_status,relocation_status,reserved[24];
} SwiftSixDof;
typedef struct {
    SwiftSixDof pose, relocation;
    double velocity[3], acceleration[3], angular[3], angular_acceleration[3];
    uint8_t reserved[48];
} SwiftController;
_Static_assert(sizeof(SwiftSixDof)==112 && offsetof(SwiftSixDof,y)==16 &&
        offsetof(SwiftSixDof,rw)==32 && offsetof(SwiftSixDof,plane_height)==72 &&
        offsetof(SwiftSixDof,reserved)==82,"unexpected Swift SixDof layout");
_Static_assert(sizeof(SwiftController)==368 && offsetof(SwiftController,relocation)==112 &&
        offsetof(SwiftController,velocity)==224,"unexpected Swift AlgoResult layout");
typedef struct {
    int64_t ns;
    double floor_y;
    bool hands;
    bool first_read; /* Output only. Never log pose values or identify the reader. */
    XrPosef head;
    XrPosef grip[2];    /* relative to LOCAL */
    XrPosef global[2];  /* relative to the floor space */
} PreviewSample;
enum { PREVIEW_IDLE, PREVIEW_MISSING, PREVIEW_AVAILABLE };
enum PreviewPart { PREVIEW_FLOOR, PREVIEW_HEAD, PREVIEW_HANDS };

bool preview_location(const XrSpaceLocation *loc);
int64_t preview_acquire(void);
bool preview_live(int64_t id);
void preview_clear(int64_t id);
void preview_release(int64_t id);
bool preview_publish(int64_t id,const PreviewSample *sample);
/* Current owner only. Zero means unavailable, otherwise a tracking generation. */
uint64_t preview_peek_floor(int64_t id,int64_t now,float *height);
int preview_read(int64_t now,enum PreviewPart part,PreviewSample *sample);
int preview_head(const PreviewSample *sample,SwiftSixDof *head);
int preview_hands(const PreviewSample *sample,SwiftController *gl,SwiftController *gr,
                  SwiftController *left,SwiftController *right);
#endif
