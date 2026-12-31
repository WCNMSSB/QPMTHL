// Historical 6DoF from the same OpenXR session that displays the V1 stock card.
#ifndef QPH_DK_HEAD_H
#define QPH_DK_HEAD_H
#include <math.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>
#include <time.h>
#include "openxr/openxr.h"

typedef XrResult (*DkHeadConvert)(XrInstance,const struct timespec *,XrTime *);
typedef XrResult (*DkHeadLocate)(XrSpace,XrSpace,XrTime,XrSpaceLocation *);
typedef struct {
    uint64_t epoch;
    int64_t bootNs;
    double position[3],orientation[4];
} DkHeadReply;
_Static_assert(sizeof(DkHeadReply)==72,"DK head reply layout");

typedef struct {
    pthread_mutex_t lock;
    uint64_t lease,epoch;
    XrInstance instance;
    XrSpace view,floor;
    DkHeadConvert convert;
    DkHeadLocate locate;
    XrTime validAfter;
    bool active;
} DkHeadSource;
#define DK_HEAD_SOURCE_INIT {.lock=PTHREAD_MUTEX_INITIALIZER}

#ifndef DK_HEAD_CLOCK
static int64_t dk_head_clock(clockid_t clock) {
    struct timespec value;
    if (clock_gettime(clock,&value)) return -1;
    return (int64_t)value.tv_sec*1000000000LL+value.tv_nsec;
}
#define DK_HEAD_CLOCK dk_head_clock
#endif

// A high positive range distinguishes local-calibration epochs from Connect.
static void dk_head_epoch(DkHeadSource *source) {
    source->epoch=(source->epoch+1) & UINT64_C(0x3fffffffffffffff);
    source->epoch|=UINT64_C(0x4000000000000000);
}
static bool dk_head_begin(DkHeadSource *source,uint64_t lease,XrInstance instance,
                          DkHeadConvert convert,DkHeadLocate locate) {
    if (!lease || !instance || !convert || !locate) return false;
    pthread_mutex_lock(&source->lock);
    bool accepted=source->lease==0;
    if (accepted) {
        source->lease=lease;
        source->instance=instance;
        source->convert=convert;
        source->locate=locate;
        source->active=false;
        source->validAfter=0;
        source->view=source->floor=XR_NULL_HANDLE;
        dk_head_epoch(source);
    }
    pthread_mutex_unlock(&source->lock);
    return accepted;
}
static void dk_head_publish(DkHeadSource *source,uint64_t lease,XrSpace view,XrSpace floor,
                            bool active,bool reset,XrTime validAfter) {
    pthread_mutex_lock(&source->lock);
    if (source->lease==lease) {
        if (reset) dk_head_epoch(source);
        source->view=view;
        source->floor=floor;
        source->validAfter=validAfter;
        source->active=active && view && floor;
    }
    pthread_mutex_unlock(&source->lock);
}
static void dk_head_end(DkHeadSource *source,uint64_t lease) {
    pthread_mutex_lock(&source->lock);
    if (source->lease==lease) {
        source->lease=0;
        source->instance=XR_NULL_HANDLE;
        source->view=source->floor=XR_NULL_HANDLE;
        source->convert=NULL;
        source->locate=NULL;
        source->active=false;
        source->validAfter=0;
        dk_head_epoch(source);
    }
    pthread_mutex_unlock(&source->lock);
}
static bool dk_head_query(DkHeadSource *source,uint64_t lease,int64_t stamp,DkHeadReply *out) {
    if (!out) return false;
    memset(out,0,sizeof(*out));
    if (!lease || stamp<=0) return false;
    pthread_mutex_lock(&source->lock);
    bool valid=false;
    if (source->lease==lease && source->active && source->instance && source->view && source->floor &&
            source->convert && source->locate) {
        int64_t before=DK_HEAD_CLOCK(CLOCK_BOOTTIME), mono=DK_HEAD_CLOCK(CLOCK_MONOTONIC),
            after=DK_HEAD_CLOCK(CLOCK_BOOTTIME);
        if (before>0 && mono>0 && after>=before && after-before<=1000000 &&
                stamp<=before && after-stamp<=100000000) {
            int64_t time=mono-(before+(after-before)/2-stamp);
            struct timespec requested={.tv_sec=time/1000000000LL,.tv_nsec=time%1000000000LL};
            XrTime xrTime=0;
            XrSpaceLocation location={.type=XR_TYPE_SPACE_LOCATION};
            const XrSpaceLocationFlags flags=XR_SPACE_LOCATION_ORIENTATION_VALID_BIT |
                XR_SPACE_LOCATION_POSITION_VALID_BIT | XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT |
                XR_SPACE_LOCATION_POSITION_TRACKED_BIT;
            if (time>0 && source->convert(source->instance,&requested,&xrTime)==XR_SUCCESS && xrTime>0 &&
                    xrTime>=source->validAfter &&
                    source->locate(source->view,source->floor,xrTime,&location)==XR_SUCCESS &&
                    (location.locationFlags&flags)==flags) {
                XrPosef pose=location.pose;
                double norm=(double)pose.orientation.x*pose.orientation.x+
                    (double)pose.orientation.y*pose.orientation.y+(double)pose.orientation.z*pose.orientation.z+
                    (double)pose.orientation.w*pose.orientation.w;
                valid=isfinite(pose.position.x) && isfinite(pose.position.y) && isfinite(pose.position.z) &&
                    isfinite(norm) && norm>0.999 && norm<1.001;
                if (valid) *out=(DkHeadReply){source->epoch,stamp,
                    {pose.position.x,pose.position.y,pose.position.z},
                    {pose.orientation.x,pose.orientation.y,pose.orientation.z,pose.orientation.w}};
            }
        }
    }
    pthread_mutex_unlock(&source->lock);
    return valid;
}
#endif
