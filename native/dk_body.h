// Neo3 b5902 SwiftTracker::fillTrackerPose, f78d8..f7ea4. The algorithm
// returns 24 records with a 248-byte stride. Connect consumes only 240.
#pragma once
#include "dk_calibration.h"
#include "dk_body_wire.h"
#include "dk_support.h"
#include <algorithm>
#include <cstring>
#include <dlfcn.h>

namespace dk {
struct VendorJoint {
    DkJoint joint;
    uint64_t extension;
};
static_assert(sizeof(VendorJoint)==248);
// fillTrackerPose copies six 24-byte records at algo_result_t +82. In
// algGetBodyTransform 2c338/2c33c, byte 0 of each latest controller record
// selects current or cached tracking. These are not angular velocities.
struct TrackingInfo { uint8_t state, reserved[23]; };
static_assert(sizeof(TrackingInfo)==24);
using Transform=int (*)(DkPose *,double (*)[3],int *,DkPose *,VendorJoint *,TrackingInfo *);

// The DK algorithm maps its input axes to (-y,x,z) for the output skeleton.
// Apply the inverse rotation to the XR vectors and quaternion vector part.
// Sensor axes remain in the original tracker frame.
inline void toDk(double *v) {
    double x=v[0];
    v[0]=v[1]; v[1]=-x;
}
template<class Pose> inline void fromXr(Pose &p) {
    toDk(p.position);
    toDk(p.orientation);
}

class BodySolver {
    Transform transform=nullptr;
    int64_t used[2]{};
    DkBody previous{};
    FootSupport support;
    // Some vendor builds leave unused vector fields and padding uninitialized.
    // Copy only typed pose fields and the action flags. Derive velocities from
    // successive valid results, with no prediction or integration of stale data.
    static void derivatives(DkJoint &out,const DkJoint &old,double dt,bool haveVelocity) {
        const double *q=out.global.orientation, *p=old.global.orientation;
        double sign=(q[0]*p[0]+q[1]*p[1]+q[2]*p[2]+q[3]*p[3])<0 ? -1.0 : 1.0;
        for (int k=0;k<3;k++) {
            const int a=(k+1)%3, b=(k+2)%3;
            out.linear[k]=(out.global.position[k]-old.global.position[k])/dt;
            // Vector part of q * inverse(p), on the shortest arc.
            out.angular[k]=sign*(p[3]*q[k]-q[3]*p[k]-q[a]*p[b]+q[b]*p[a]);
        }
        const double *w=out.angular;
        const double s=std::sqrt(w[0]*w[0]+w[1]*w[1]+w[2]*w[2]);
        const double scale=s>1e-8 ? 2.0*std::asin(std::min(1.0,s))/(dt*s) : 2.0/dt;
        for (int k=0;k<3;k++) {
            out.angular[k]*=scale;
            if (haveVelocity) {
                out.acceleration[k]=(out.linear[k]-old.linear[k])/dt;
                out.angularAcceleration[k]=(out.angular[k]-old.angular[k])/dt;
            }
        }
    }
    bool velocity=false, observed=false;
public:
    bool init(void *lib) {
        auto mode=reinterpret_cast<int (*)(int)>(dlsym(lib,"algSetSwiftMode"));
        transform=reinterpret_cast<Transform>(dlsym(lib,"algGetBodyTransform"));
        return transform && mode && mode(1)==0;
    }
    void clear() { previous={}; velocity=false; support={}; }
    void sample(int slot,const SensorInput &input) {
        support.sample(slot,input.gyro,input.acceleration);
    }
    bool solve(DkMotion &motion,const Calibration &cal,const int64_t (&host)[2],DkBody &out,
               bool observe=false) {
        int64_t t=motion.poses[0].hostNs, now=motion.poses[3].hostNs;
        if (!motion.epoch || t<=0 || now<t || now-t>100000000 ||
                !cal.calibrated || !transform || cal.phase!=0 ||
                t-std::min(host[0],host[1])>150000000) return false;
        int64_t pair=std::max(host[0],host[1]);
        if (pair-std::min(host[0],host[1])>75000000) return false;
        if (observe) {
            // A single measured head/hand update can maintain vendor IK on
            // slow BLE links. Require the exact last solved pair and XR space.
            // Never release a body or change the public derivative baseline.
            if (observed || previous.epoch!=motion.epoch || previous.joints[0].local.hostNs!=pair ||
                    used[0]!=host[0] || used[1]!=host[1] || t-pair<30000000 || t-pair>65000000 ||
                    now-pair>90000000) return false;
        } else if (host[0]<=used[0] || host[1]<=used[1] || t!=pair) return false;
        for (int i=0;i<6;i++) {
            if (!dk_pose_valid(&motion.poses[i],i<3?t:now)) return false;
            for (int j=0;j<3;j++) {
                if (!(std::abs(motion.acceleration[i][j])<1000)) return false;
            }
            fromXr(motion.poses[i]);
            toDk(motion.acceleration[i]);
            // b5902 2c92c and 2cbd4 divide controller positions by 1000.
            // 288cc does the same for controller acceleration. Head positions
            // and the application's private wire format are always in metres.
            if (i%3!=0) for (int j=0;j<3;j++) {
                motion.poses[i].position[j]*=1000;
                motion.acceleration[i][j]*=1000;
            }
        }
        observed=observe;
        used[0]=host[0]; used[1]=host[1];
        int hands[2]{1,1};
        // All input poses already share Connect's floor reference space.
        DkPose offset{t,{0,0,0},{0,0,0,1}};
        VendorJoint raw[24]{};
        // Every input passed the runtime's valid and tracked tests. Leave
        // optional vendor metadata absent. Never request cached poses (2/4).
        TrackingInfo info[6]{};
        if (transform(motion.poses,motion.acceleration,hands,&offset,raw,info)) return false;
        if (observe) return true;
        out={};
        out.epoch=motion.epoch;
        for (int i=0;i<24;++i) {
            const DkJoint &src=raw[i].joint;
            auto &dst=out.joints[i];
            dst.role=src.role;
            dst.local=src.local;
            dst.global=src.global;
            dst.action=src.action;
        }
        const int64_t stamp=out.joints[0].local.hostNs;
        if (stamp<t || stamp>now || !dk_body_valid(&out)) return false;
        const int64_t elapsed=stamp-previous.joints[0].local.hostNs;
        bool continuous=previous.epoch==motion.epoch && elapsed>=1000000 && elapsed<250000000;
        support.apply(out,cal.roles,continuous);
        if (!dk_body_valid(&out)) return false;
        if (continuous) {
            for (int i=0;i<24;++i)
                derivatives(out.joints[i],previous.joints[i],elapsed*1e-9,velocity);
            if (!dk_body_valid(&out)) return false;
        }
        velocity=continuous;
        previous=out;
        return true;
    }
};
} // namespace dk
