// Private little-endian ARM64 records. No C++ objects or vendor padding are sent.
#pragma once
#include <stdint.h>
#include <stddef.h>
#include <math.h>
typedef struct {
    int64_t hostNs;
    double position[3], orientation[4];
} DkPose;
typedef struct {
    uint64_t epoch;
    DkPose poses[6]; // fitted time, then latest time, each in head/left/right order
    double acceleration[6][3]; // m/s^2
} DkMotion;
typedef struct {
    int32_t role;
    uint32_t reserved;
    DkPose local, global;
    double linear[3], acceleration[3], angular[3], angularAcceleration[3];
    uint32_t action, padding;
} DkJoint;
typedef struct {
    uint64_t epoch;
    DkJoint joints[24];
} DkBody;

#ifdef __cplusplus
#define DK_ASSERT static_assert
#else
#define DK_ASSERT _Static_assert
#endif
DK_ASSERT(sizeof(DkPose)==64 && sizeof(DkMotion)==536, "motion layout");
DK_ASSERT(sizeof(DkJoint)==240 && sizeof(DkBody)==5768, "Connect 10.6.6 output");
DK_ASSERT(offsetof(DkJoint,local)==8 && offsetof(DkJoint,global)==72 &&
          offsetof(DkJoint,linear)==136 && offsetof(DkJoint,action)==232, "Connect fields");
#undef DK_ASSERT
static inline bool dk_pose_valid(const DkPose *pose, int64_t stamp) {
    if (stamp<=0 || pose->hostNs!=stamp) return false;
    double norm=0;
    for (int i=0;i<3;i++) if (!(fabs(pose->position[i])<10000)) return false;
    for (int i=0;i<4;i++) norm+=pose->orientation[i]*pose->orientation[i];
    return norm>0.999 && norm<1.001;
}
static inline bool dk_body_valid(const DkBody *pose) {
    if (!pose || !pose->epoch) return false;
    const int64_t time=pose->joints[0].local.hostNs;
    for (int i=0;i<24;++i) {
        const DkJoint *b=&pose->joints[i];
        if (b->role!=i || b->reserved || b->padding ||
                !dk_pose_valid(&b->local,time) || !dk_pose_valid(&b->global,time)) return false;
        for (int k=0;k<3;k++)
            if (!(fabs(b->linear[k])<1000 && fabs(b->angular[k])<1000 &&
                  fabs(b->acceleration[k])<100000 && fabs(b->angularAcceleration[k])<100000)) return false;
    }
    // algGetBodyTransform may report success before its asynchronous network
    // has produced a body. Those records collapse onto the head position.
    for (int i=7;i<=8;++i) {
        double length2=0;
        for (int k=0;k<3;++k) {
            const double d=pose->joints[15].global.position[k]-pose->joints[i].global.position[k];
            length2+=d*d;
        }
        if (!(length2>0.0025 && length2<16)) return false;
    }
    return true;
}
