// Synthetic vector tests for the contact constraint. The two-APK routes
// independently exercise the pinned model, packet format and PC consumer.
#include "dk_support.h"
#include <cassert>
#include <cstdio>
#include <cstring>

using dk::FootSupport;
constexpr int64_t ms=1000000;
static bool close(double a,double b) { return std::abs(a-b)<1e-8; }
static double dist(const DkBody &b,int i,int j) {
    double sum=0;
    for (int k=0;k<3;++k) {
        double d=b.joints[i].global.position[k]-b.joints[j].global.position[k];
        sum+=d*d;
    }
    return std::sqrt(sum);
}
// Known XYZ with a nonzero knee bend. Translation of a whole leg mimics
// a bad vendor solve. The upper body and the foot's orientation are inputs.
static DkBody frame(int64_t millis,double dy=0,double dx=0) {
    DkBody b{9,{}};
    for (int i=0;i<24;i++) {
        auto &j=b.joints[i];
        j.role=i;
        j.local=j.global={(millis+2000)*ms,{0,1.6,0},{0,0,0,1}};
    }
    for (int side=0;side<2;side++) {
        auto set=[&](int k,double y,double z,unsigned flag) {
            auto &j=b.joints[k+side];
            j.global.position[0]=(side?.13:-.13)+dx;
            j.global.position[1]=y+dy;
            j.global.position[2]=z;
            j.local=j.global;
            j.action=flag;
        };
        set(1,.87,0,0); set(4,.51,-.17,0);
        set(7,.15,0,5); set(10,.10,-.125,999);
    }
    return b;
}
static void sample(FootSupport &s,int slot,double omega=0,double accel=9.81) {
    const double gyro[3]={0,omega,0},force[3]={accel,0,0};
    s.sample(slot,gyro,force);
}
static void sameLengths(const DkBody &raw,const DkBody &out) {
    assert(dk_body_valid(&out));
    for (int i=0;i<24;i++) {
        const DkJoint &j=out.joints[i];
        assert(j.action==raw.joints[i].action && j.local.hostNs==raw.joints[i].local.hostNs);
        assert(!std::memcmp(&j.global,&j.local,sizeof(DkPose)));
        if (i==0 || i%3==0 || i>11) assert(!std::memcmp(&raw.joints[i],&j,sizeof(j)));
        if (i==1 || i==2 || i==4 || i==5 || i==7 || i==8) {
            assert(close(dist(raw,i,i+3),dist(out,i,i+3)));
            // Changed world-space rotation has to turn the original bone
            // direction into the corrected one, including a lateral move.
            const double *q=j.global.orientation;
            for (int k=0;k<3;++k) {
                const double *v=raw.joints[i+3].global.position;
                const double *u=raw.joints[i].global.position;
                auto cross=[&](int c) {
                    int a=(c+1)%3,b=(c+2)%3;
                    return q[a]*(v[b]-u[b])-q[b]*(v[a]-u[a]);
                };
                int a=(k+1)%3,b=(k+2)%3;
                double turned=v[k]-u[k]+2*(q[3]*cross(k)+q[a]*cross(b)-q[b]*cross(a));
                assert(close(turned,out.joints[i+3].global.position[k]-j.global.position[k]));
            }
        }
    }
}
static void run(bool reverse) {
    FootSupport s;
    int roles[2]={reverse?8:7,reverse?7:8};
    auto step=[&](DkBody b,bool continuous=true) {
        DkBody raw=b;
        sample(s,0); sample(s,1);
        s.apply(b,roles,continuous);
        sameLengths(raw,b);
        return b;
    };
    auto y=[](const DkBody &b,int side=0){return b.joints[10+side].local.position[1];};
    auto x=[](const DkBody &b,int side=0){return b.joints[10+side].local.position[0];};
    auto reset=[&]() {
        step(frame(0),false);
        assert(close(y(step(frame(74,.02))),.12)); // no instantaneous lock
        step(frame(80));
    };
    reset();
    auto bent=step(frame(120,-.12,.05));
    assert(close(y(bent),.10) && close(y(bent,1),.10));
    assert(close(x(bent),-.13) && close(x(bent,1),.13));
    auto high=step(frame(170,.2));
    assert(y(high)>.20 && y(high)<.30);
    assert(close(y(step(frame(210))),.10));
    // Equal moderate shank rotation with partial contact, as in a squat.
    auto squat=frame(300,-.16);
    squat.joints[7].action=4; squat.joints[10].action=350;
    sample(s,0,.60); sample(s,1,.56);
    assert(close(y(step(squat)),.10));
    reset();
    // A burst in only one slot must release only that leg, including when
    // its last packet is stationary. Test both assignment orders.
    sample(s,reverse?1:0,1.2);
    auto lift=step(frame(180,.065,-.02));
    assert(close(y(lift),.165) && close(y(lift,1),.10));
    assert(close(x(lift),-.15) && close(x(lift,1),.13));
    auto air=frame(280,.09);
    air.joints[7].action=0; air.joints[10].action=5;
    for (int i=0;i<5;i++) {
        air=frame(280+100*i,.09);
        air.joints[7].action=0; air.joints[10].action=5;
        assert(close(y(step(air)),.19));
    }
    // Land farther forward, settle a 6 cm vertical bias, keep the new X.
    step(frame(780,.06,.04));
    auto landed=step(frame(880,.06,.04));
    assert(close(x(landed),-.09) && close(y(landed),.12));
    assert(close(y(step(frame(980,.06,.04))),.10));
    reset();
    sample(s,0,0,13); sample(s,1,0,13);
    auto jump=step(frame(160,.14));
    assert(close(y(jump),.24) && close(y(jump,1),.24));
    step(frame(260,.14));
    assert(close(y(step(frame(360,.14))),.24)); // clearly different level
    reset();
    auto free=frame(180,.05);
    free.joints[7].action=0; free.joints[10].action=0;
    assert(close(y(step(free)),.15));
    reset();
    assert(close(y(step(frame(180,.06),false)),.16)); // recenter or time gap
    reset();
    auto partial=frame(180,.06);
    sample(s,0);
    s.apply(partial,roles,true);
    assert(close(y(partial),.16) && close(y(step(frame(280,.05))),.15));
    reset();
    auto invalid=frame(180,.06);
    invalid.joints[10].action=1001;
    assert(close(y(step(invalid)),.16));
    reset();
    auto collapsed=frame(180,.06);
    collapsed.joints[4].global=collapsed.joints[4].local=collapsed.joints[7].global;
    assert(close(y(step(collapsed)),.16));
    reset();
    roles[0]=roles[1];
    assert(close(y(step(frame(180,.06))),.16));
}
int main() {
    run(false); run(true);
    puts("PASS DK contact, reversed slots, squat, lift, landing, double release, segment lengths and resets");
}
