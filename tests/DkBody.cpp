// An instrumented transform exercises the worker's validation and consumption
// rules. The full APK test separately requires the actual Neo3 transform.
#include "dk_body.h"
#include <cassert>
#include <limits>

static int calls;
static double x;
static bool fail;
extern "C" int algSetSwiftMode(int mode) { return mode==1 ? 0 : -1; }
extern "C" int algGetBodyTransform(DkPose *poses,double (*accel)[3],int *hands,DkPose *offset,
                                   dk::VendorJoint *result,dk::TrackingInfo *state) {
    ++calls;
    assert(hands[0]==1 && hands[1]==1 && !state[3].state && !state[5].state);
    assert(poses[0].hostNs==offset->hostNs && !offset->position[0] && offset->orientation[3]==1);
    assert(poses[0].position[0]==1.75 && poses[0].position[1]==-.5);
    assert(poses[1].position[0]==1250 && poses[1].position[1]==250);
    assert(poses[2].position[0]==1250 && poses[2].position[1]==-250);
    assert(accel[0][1]==-.25 && accel[4][1]==-250);
    if (fail) return -1;
    for (int i=0;i<24;i++) {
        auto &j=result[i].joint;
        j.role=i;
        j.global=j.local={poses[0].hostNs,{x,.1*i,0},{0,0,0,1}};
        j.reserved=1; // foreign padding and velocities must never cross the pipe
        j.linear[0]=999;
    }
    return 0;
}

static DkMotion input(int64_t stamp,uint64_t epoch=12) {
    DkMotion m{epoch,{},{}};
    for (int i=0;i<6;i++) {
        const double x[]={.5,-.25,.25};
        m.poses[i]={stamp+(i>=3?3000000:0),{x[i%3],i%3?1.25:1.75,0},{0,0,0,1}};
        m.acceleration[i][0]=.25;
    }
    return m;
}
int main() {
    const int64_t ms=1000000,t=1000*ms;
    int64_t host[2]={t-3*ms,t};
    dk::Calibration cal{};
    dk::BodySolver solver;
    DkBody output{};
    void *self=dlopen(nullptr,RTLD_NOW);
    assert(self && solver.init(self));
    auto run=[&](DkMotion m,bool observe=false) { return solver.solve(m,cal,host,output,observe); };
    auto extra=[&](int dt,int epoch=12) { return run(input(t+dt*ms,epoch),true); };
    assert(!run(input(t)) && !extra(50));
    cal.calibrated=true;
    assert(!extra(50) && !run(input(t-1)) && !run(input(t+1)));
    cal.phase=3;
    assert(!run(input(t)));
    cal.phase=0;
    host[0]=t-76*ms;
    assert(!run(input(t)));
    host[0]=t-3*ms;
    DkMotion broken=input(t);
    broken.poses[2].orientation[3]=0;
    assert(!run(broken));
    broken=input(t);
    broken.acceleration[5][0]=std::numeric_limits<double>::quiet_NaN();
    assert(!run(broken) && !calls);
    assert(run(input(t)) && calls==1 && dk_body_valid(&output));
    assert(!output.joints[0].linear[0] && !output.joints[0].reserved);
    DkBody first=output;
    x=1.0;
    assert(!run(input(t)) && !extra(29) && !extra(66) && !extra(50,13) && calls==1);
    assert(extra(50) && calls==2 && !extra(51));
    assert(!memcmp(&first,&output,sizeof(output)));
    host[0]+=100*ms;
    assert(!run(input(host[0])) && !extra(50));
    host[1]+=100*ms;
    x=.2;
    assert(run(input(t+100*ms)) && calls==3);
    assert(std::abs(output.joints[7].linear[0]-2.0)<1e-6);
    // A failed internal update is still a consumed call. It may neither
    // publish its own body nor overwrite the last public velocity sample.
    fail=true;
    assert(!extra(150) && calls==4);
    fail=false;
    assert(!extra(151) && calls==4);
    x=.5;
    for (auto &h:host) h+=100*ms;
    assert(run(input(t+200*ms)) && calls==5);
    assert(std::abs(output.joints[8].acceleration[0]-10.0)<1e-6);
    for (auto &h:host) h+=100*ms;
    assert(run(input(t+300*ms,13)) && !output.joints[8].linear[0]);
    assert(!extra(350));
    solver.clear();
    assert(!extra(350,13) && !run(input(t+300*ms,13)));
    for (auto &h:host) h+=100*ms;
    x=.6;
    assert(run(input(t+400*ms,13)) && !output.joints[8].linear[0]);
    for (auto &h:host) h+=249*ms;
    x=.7;
    assert(run(input(t+649*ms,13)) && output.joints[8].linear[0]>.4);
    for (auto &h:host) h+=250*ms;
    x=.9;
    assert(run(input(t+899*ms,13)) && !output.joints[8].linear[0] &&
           !output.joints[8].acceleration[0]);
    puts("PASS DK body matching, space changes, single observation, measured-frame derivatives");
}
