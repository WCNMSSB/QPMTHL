// Test-only access to the mock runtime, never included by quest_xr.c.
typedef struct {
    XrBool32 enabled;
    XrSpaceLocation head;
    XrView stereo[2];
    XrViewStateFlags flags;
    XrSessionState state;
    uintptr_t handle;
    XrSpace last, space;
    XrTime time;
    XrCompositionLayerProjectionView output[2];
    XrResult result;
    XrBool32 settings;
    uint32_t layers;
    int64_t conversionTime;
    XrTime headQueryTime;
    XrBool32 body;
    XrSpaceLocation hand[2];
    void (*history)(int,XrTime,XrSpaceLocation *);
} TestStereo;

typedef struct {
    XrBool32 active, advertise, reject;
    XrResult wait, release, destroy, create, enumerate;
    uintptr_t last;
    int64_t format;
    unsigned creates;
} TestColor;

typedef struct {
    XrBool32 active, reject_binding;
    XrResult action, space, locate;
    unsigned bind_calls, binds, actions, spaces, queries, drops;
    XrSpaceLocationFlags flags;
    XrSpaceVelocityFlags velocity;
    XrVector3f offset;
    XrTime time;
    XrSpace base;
} TestGrip;
