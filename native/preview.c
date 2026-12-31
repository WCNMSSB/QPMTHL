#include "preview.h"
#include <math.h>
#include <pthread.h>
#include <string.h>

static pthread_mutex_t lock=PTHREAD_MUTEX_INITIALIZER;
static int64_t sequence,current;
static PreviewSample latest;
static uint64_t discontinuity, lost_grips;
static bool read_once[PREVIEW_HANDS+1];

static void invalidate(void) {
    latest=(PreviewSample){0};
    if (!++discontinuity) ++discontinuity; /* zero denotes an invalid UI read */
}

int64_t preview_acquire(void) {
    pthread_mutex_lock(&lock);
    int64_t id=sequence=sequence==INT64_MAX ? 1 : sequence+1;
    current=id;
    memset(read_once,0,sizeof(read_once));
    invalidate();
    pthread_mutex_unlock(&lock);
    return id;
}
bool preview_live(int64_t id) {
    pthread_mutex_lock(&lock);
    bool live=id && id==current;
    pthread_mutex_unlock(&lock);
    return live;
}
void preview_clear(int64_t id) {
    pthread_mutex_lock(&lock);
    if (id==current) invalidate();
    pthread_mutex_unlock(&lock);
}
void preview_release(int64_t id) {
    pthread_mutex_lock(&lock);
    if (id==current) {
        invalidate();
        current=0;
    }
    pthread_mutex_unlock(&lock);
}
static bool finite_pose(XrPosef p) {
    XrQuaternionf q=p.orientation;
    float sum=q.x*q.x+q.y*q.y+q.z*q.z+q.w*q.w;
    return sum>.99f && sum<1.01f && isfinite(p.position.x) && isfinite(p.position.y) && isfinite(p.position.z);
}
bool preview_location(const XrSpaceLocation *loc) {
    XrSpaceLocationFlags flags=XR_SPACE_LOCATION_ORIENTATION_VALID_BIT |
        XR_SPACE_LOCATION_POSITION_VALID_BIT | XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT |
        XR_SPACE_LOCATION_POSITION_TRACKED_BIT;
    return (loc->locationFlags & flags)==flags && finite_pose(loc->pose);
}

bool preview_publish(int64_t id,const PreviewSample *sample) {
    bool valid=sample->ns>0 && isfinite(sample->floor_y) && finite_pose(sample->head);
    if (sample->hands) for (int i=0;i<2;i++)
        valid=valid && finite_pose(sample->grip[i]) && finite_pose(sample->global[i]);
    pthread_mutex_lock(&lock);
    if (!id || current!=id || sample->ns<=latest.ns) valid=false;
    else if (!valid) invalidate();
    else {
        if (latest.hands && !sample->hands) ++lost_grips;
        latest=*sample;
    }
    pthread_mutex_unlock(&lock);
    return valid;
}
static bool fresh(int64_t now,int64_t stamp) {
    return stamp>0 && now>=stamp && now-stamp<80000000;
}
uint64_t preview_peek_floor(int64_t id,int64_t now,float *height) {
    // The UI is not a Unity joint. Reading the newest published sample here
    // must neither pin a frame nor consume a first-read milestone.
    if (!height) return 0;
    pthread_mutex_lock(&lock);
    bool ready=id && id==current && fresh(now,latest.ns);
    *height=ready ? (float)latest.floor_y : NAN;
    uint64_t generation=ready ? discontinuity : 0;
    pthread_mutex_unlock(&lock);
    return generation;
}
int preview_read(int64_t now,enum PreviewPart part,PreviewSample *out) {
    // SwiftDeviceInputReader reads floor once per joint, then head, then
    // controllers on the same Unity thread. Keep one sample for that sequence.
    // A recenter, missing tracking or lease change cancels even a pinned read.
    static _Thread_local struct {
        enum PreviewPart previous;
        unsigned joints;
        uint64_t generation, grips;
        int64_t owner;
        PreviewSample sample;
    } batch;
    pthread_mutex_lock(&lock);
    int status=current ? PREVIEW_MISSING : PREVIEW_IDLE;
    bool continuing=batch.owner && (part==PREVIEW_HANDS || batch.previous==PREVIEW_FLOOR);
    // A caller which reads only the floor must not pin it forever. The Swift
    // P/Invoke body buffer contains at most 32 joints (5952 bytes in total).
    if (part==PREVIEW_FLOOR && (batch.joints>=32 || batch.owner!=current ||
            !fresh(now,batch.sample.ns))) continuing=false;
    if (!continuing || !current) {
        batch.joints=0;
        batch.owner=current;
        batch.generation=discontinuity;
        batch.grips=lost_grips;
        batch.sample=latest;
    }
    if (part==PREVIEW_FLOOR) ++batch.joints;
    batch.previous=part;
    if (current && batch.owner==current && batch.generation==discontinuity &&
            fresh(now,batch.sample.ns)) {
        *out=batch.sample;
        if (batch.grips!=lost_grips) out->hands=false;
        out->first_read=(part!=PREVIEW_HANDS || out->hands) && !read_once[part];
        if (out->first_read) read_once[part]=true;
        status=PREVIEW_AVAILABLE;
    } else *out=(PreviewSample){0};
    if (part==PREVIEW_HANDS || !current) {
        batch.owner=0;
        batch.sample=(PreviewSample){0};
    }
    pthread_mutex_unlock(&lock);
    return status;
}

static SwiftSixDof convert(int64_t ns,XrPosef pose,double floor_y,double scale) {
    // Unity already performs the handedness conversion. Preserve XR's -Z forward
    // and quaternion signs. Only the original PICO plug-in's Y correction belongs here.
    return (SwiftSixDof){.timestamp=ns,.x=pose.position.x*scale,.y=(pose.position.y-floor_y)*scale,
        .z=pose.position.z*scale,.rw=pose.orientation.w,.rx=pose.orientation.x,
        .ry=pose.orientation.y,.rz=pose.orientation.z};
}
int preview_head(const PreviewSample *sample,SwiftSixDof *head) {
    if (!head) return -1;
    if (!sample->ns) {
        *head=(SwiftSixDof){0};
        return -1;
    }
    *head=convert(sample->ns,sample->head,sample->floor_y,1);
    return 0;
}
int preview_hands(const PreviewSample *sample,SwiftController *gl,SwiftController *gr,
                  SwiftController *left,SwiftController *right) {
    if (!gl || !gr || !left || !right) return -1;
    if (!sample->hands || !sample->ns) {
        // P/Invoke marshals ref structs back even for an error. Erase prior
        // inputs and return failure, never a valid identity pose.
        *gl=*gr=*left=*right=(SwiftController){0};
        return -1;
    }
    // The original API returns one status for the pair. Never fill a missing
    // controller from the other hand, the aim ray or a previous frame.
    SwiftController *targets[]={gl,gr,left,right};
    for (int i=0;i<4;i++) {
        XrPosef pose=i<2 ? sample->global[i] : sample->grip[i-2];
        *targets[i]=(SwiftController){.pose=convert(sample->ns,pose,i<2 ? 0 : sample->floor_y,1000)};
    }
    return 0;
}
