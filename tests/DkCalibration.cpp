// Test-only substitutes exercise the production controller, not a wearer/model.
#include "dk_calibration.h"
#include <cassert>
#include <limits>

static int status[2]{}, assigned[2]{7,8}, calls[4]{};
static int slot(const std::string &key) { return key=="a"?0:1; }
static int record(const dk::SensorInput &,std::string key,const dk::HeadInput &) {
    ++calls[0]; return status[slot(key)];
}
static int align(std::string key) { ++calls[1]; return status[slot(key)]; }
static int segment(std::string key) { ++calls[2]; return status[slot(key)]; }
static int identify(std::string key,int *role) {
    ++calls[3]; *role=assigned[slot(key)]; return status[slot(key)];
}

int main() {
    const std::string keys[2]{"a","b"};
    dk::Calibration c{record,align,segment,identify};
    dk::SensorInput imu{100000000000,1000000,25,{0,0,0},{0,0,9.81},{20,0,40}};
    dk::HeadInput head{imu.hostNs,{0,1.72,0},{0,0,0,1}};
    auto capture=[&] { for (int k=0;k<2;++k) assert(c.capture(k,imu,keys[k],head)); };
    assert(!c.capture(0,imu,keys[0],head));
    assert(c.change(0,keys)==128 && !c.calibrated);
    assert(c.change(1,keys)==0);
    assert(c.change(0,keys)==128 && calls[1]==2 && !c.completed[0]);
    // A successful real algorithm call remains necessary after both captures.
    c.change(1,keys); capture(); status[0]=7;
    assert(c.change(0,keys)==128 && !c.completed[0]);
    status[0]=0;
    c.change(1,keys); capture();
    assert(c.change(2,keys)==0 && c.completed[0]);
    capture(); assert(c.change(3,keys)==0 && c.completed[1]);
    capture(); assert(c.change(0,keys)==0 && c.calibrated);
    assert(c.roles[0]==7 && c.roles[1]==8 && c.change(0,keys)==0);
    assert(c.change(4,keys)==0 && !c.calibrated && c.roles[0]==-1);
    // A later stage cannot inherit an absent standing step, even with all-zero
    // vendor returns. Distinct fake roles alone cannot qualify this fixture.
    c.change(2,keys); capture(); assert(c.change(3,keys)==128);
    capture(); assert(c.change(0,keys)==128 && !c.calibrated);
    c.change(1,keys); capture(); c.change(0,keys);
    c.change(2,keys); capture(); c.change(0,keys);
    c.change(3,keys); capture(); assigned[1]=7;
    assert(c.change(0,keys)==16 && !c.calibrated);
    assigned[1]=24;
    c.change(3,keys); capture(); assert(c.change(0,keys)==16 && !c.calibrated);
    assert(c.change(5,keys)==0 && c.change(6,keys)==UINT32_MAX);
    assert(dk::Calibration::error(-1)==0x80000000u);
    assert((dk::Calibration::error(1)|dk::Calibration::error(2))==6);
    c.change(1,keys);
    head.hostNs=imu.hostNs+30000000; assert(c.capture(0,imu,keys[0],head));
    ++head.hostNs; assert(!c.capture(0,imu,keys[0],head));
    head.hostNs=imu.hostNs; head.orientation[3]=0;
    assert(!c.capture(0,imu,keys[0],head));
    head.orientation[3]=1; head.position[0]=std::numeric_limits<double>::quiet_NaN();
    assert(!c.capture(0,imu,keys[0],head));
    head.position[0]=0; status[0]=5;
    unsigned previous=c.captured[0];
    assert(!c.capture(0,imu,keys[0],head) && c.captured[0]==previous);
    assert(!c.capture(2,imu,keys[0],head));
    puts("PASS DK wearing controller with test substitutes: ordered stages, both records, vendor masks, roles and head bounds");
}
