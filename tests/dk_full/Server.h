// Connect 10.6.6, pinned in tests/dk_full.py. Dispatch to the real exported
// OpenXrProgramImpl methods with the packaged OpenXR function pointers. No
// Android service, network, PC or game needed. Capture the listener arguments.
#include "BodyEvent.h"
static struct {
    uintptr_t owner[256],methods[32],listener[16],callbacks[16];
    int (*update)(void *,int64_t,void *);
    int (*destroy)(void *);
    void (*prompt)(void *,const BodyEvent *);
    void (*init_prompt)(BodyEvent *,void *,bool);
    void (*destroy_prompt)(BodyEvent *);
    uintptr_t render[64],bridge[16],java[16];
    int launch[2],launches;
    int notifications,frames,calibrated;
    Links links;
    uint8_t *output;
} server;
static void notified(void *listener,int active,Links *links) {
    assert(listener==server.listener && server.notifications++==0);
    server.calibrated=active;
    server.links=*links;
    unsigned before=rpc.states;
    bool changed=rpc.calibrated!=!!active || rpc.links.count!=links->count ||
        memcmp(links->ids,rpc.links.ids,links->count);
    rpc.state(server.render,active,links);
    if (rpc.states!=before) {
        uint8_t expected[14]={(uint8_t)active,links->count};
        memcpy(expected+2,links->ids,links->count);
        capture('L',expected,2+links->count);
    }
    assert(rpc.states==before+changed && rpc.calibrated==!!active && !rpc.control[1]);
    assert(rpc.links.count==links->count && !memcmp(links->ids,rpc.links.ids,links->count));
}
static void received(void *listener,uint8_t *joints) {
    assert(listener==server.listener && server.notifications==1 && server.frames++==0);
    assert(server.calibrated && server.output==joints);
    unsigned before=rpc.count;
    rpc.joints(server.render,joints);
    assert(rpc.count==before+1 && !rpc.control[1]);
}
static void launched(void *bridge,const int *args) {
    assert(bridge==server.bridge && !server.launches++);
    memcpy(server.launch,args,sizeof(server.launch));
}
static void server_prompt(int prompt) {
    // The PC side of StartBodyTrackingCalibAppEvent is a local fixture.
    // Feed field 3 (whether to ask for confirmation) through the real parser.
    uint8_t wire[]={0x18,(uint8_t)prompt};
    BodyEvent event={0};
    server.init_prompt(&event,NULL,false);
    assert(rpc.parse(&event,wire,sizeof(wire)));
    server.launches=0;
    server.prompt(server.render,&event);
    server.destroy_prompt(&event);
    assert(server.launches==1 && server.launch[0]==0 && server.launch[1]==prompt);
}
static void server_setup(XrSession session,PFN_xrVoidFunction pose,PFN_xrVoidFunction connected,
                         PFN_xrVoidFunction calibrated,PFN_xrVoidFunction mode,PFN_xrVoidFunction config) {
    void *lib=dlopen("libstreaming_server.so",RTLD_NOW|RTLD_LOCAL);
    if (!lib) fprintf(stderr,"Connect server: %s\n",dlerror());
    assert(lib);
    rpc_setup(lib,server.render);
#define API(method) dlsym(lib,"_ZN9ps_engine17OpenXrProgramImpl" method)
    void (*init)(void *)=API("17InitXrProcAddressEv");
    int (*create)(void *,const void *)=API("17CreateBodyTrackerERKN9ps_common21BodyTrackerCreateInfoE");
    server.destroy=API("18DestroyBodyTrackerEv");
    server.update=API("28HandleUpdateBodyTrackingDataElRN9ps_common18BodyJointLocationsE");
    server.methods[200/8]=(uintptr_t)API("19GetBodyTrackingDataElRN9ps_common18BodyJointLocationsE");
    server.methods[224/8]=(uintptr_t)API("24GetBodyTrackerCalibratedERi");
    server.methods[232/8]=(uintptr_t)API("23GetConnectedBodyTrackerERN9ps_common24ConnectedBodyTrackerPICOE");
    server.methods[240/8]=(uintptr_t)API("18GetBodyTrackerModeERN9ps_common15BodyTrackerModeE");
    server.methods[248/8]=(uintptr_t)dlsym(lib,"_ZNK9ps_engine17OpenXrProgramImpl14SessionRunningEv");
    server.prompt=dlsym(lib,"_ZN10ps_service17VideoRenderOpenXR25StartBodyTrackingCalibAppERKN6ps_rpc30StartBodyTrackingCalibAppEventE");
    server.init_prompt=dlsym(lib,"_ZN6ps_rpc30StartBodyTrackingCalibAppEventC2EPN6google8protobuf5ArenaEb");
    server.destroy_prompt=dlsym(lib,"_ZN6ps_rpc30StartBodyTrackingCalibAppEventD1Ev");
#undef API
    assert(init && create && server.destroy && server.methods[30] && server.methods[31]);
    assert(server.prompt && server.init_prompt && server.destroy_prompt);
    assert(server.update && server.methods[25] && server.methods[28] && server.methods[29]);
    server.owner[0]=(uintptr_t)server.methods;
    server.owner[104/8]=(uintptr_t)instance;
    server.owner[832/8]=(uintptr_t)server.listener;
    server.owner[112/8]=(uintptr_t)session;
    // OS session state and the enabled-by-default preference are inputs.
    // Slot lookups and tracker creation must succeed in the original library.
    ((uint8_t *)server.owner)[664]=1;
    init(server.owner);
    assert(server.owner[1008/8]==(uintptr_t)mode && server.owner[1016/8]==(uintptr_t)pose);
    assert(server.owner[1024/8]==(uintptr_t)connected && server.owner[1040/8]==(uintptr_t)calibrated);
    assert(server.owner[1056/8]==(uintptr_t)config);
    uint32_t settings[13]={0};
    assert(create(server.owner,settings)==2 && !((uint8_t *)server.owner)[0x443]);
    ((uint8_t *)server.owner)[546]=1;
    assert(!create(server.owner,settings) && ((uint8_t *)server.owner)[0x443]);
    server.render[208/8]=(uintptr_t)server.owner;
    server.render[88/8]=(uintptr_t)server.bridge;
    server.bridge[0]=(uintptr_t)server.java;
    server.java[104/8]=(uintptr_t)launched;
    server.listener[0]=(uintptr_t)server.callbacks;
    server.callbacks[80/8]=(uintptr_t)notified;
    server.callbacks[64/8]=(uintptr_t)received;
}
static void vector_matches(const uint8_t *out,const double *v,int n) {
    for (int i=0;i<n;++i) {
        float f;
        memcpy(&f,out+4*i,4);
        assert(isfinite(f) && f==(float)v[i]);
    }
}
static void pose_matches(const uint8_t *out,const DkPose *v) {
    // The C++ ps_common::Pose contains WXYZ, then XYZ.
    vector_matches(out,v->orientation+3,1);
    vector_matches(out+4,v->orientation,3);
    vector_matches(out+16,v->position,3);
}
static void check_frame(const uint8_t *out,const DkJoint *frame) {
    const int counts[]={12,976,1752,2528,2628};
    for (int i=0;i<5;i++) {
        uint32_t count;
        memcpy(&count,out+counts[i],4);
        assert(count==24);
    }
    for (int i=0;i<24;i++) {
        const DkJoint *j=frame+i;
        pose_matches(out+24+40*i,&j->local);
        pose_matches(out+2632+28*i,&j->global);
        vector_matches(out+992+32*i,j->linear,3);
        vector_matches(out+1004+32*i,j->angular,3);
        vector_matches(out+1768+32*i,j->acceleration,3);
        vector_matches(out+1780+32*i,j->angularAcceleration,3);
        assert(!memcmp(out+2532+4*i,&j->action,4));
    }
}

static void server_poll(int calibrated,const DkJoint *frame) {
    _Alignas(16) uint8_t out[4096];
    memset(out,0,sizeof(out));
    server.frames=server.notifications=0;
    server.output=out;
    int rc=server.update(server.owner,boot(),out);
    assert(server.notifications==1 && server.calibrated==calibrated);
    assert(server.frames==calibrated);
    if (!calibrated) { assert(rc==-1); return; }
    assert(rc==0 && server.links.count==2 && out[8]==1);
    check_frame(out,frame);
    assert(!memcmp(out,rpc.decoded,9)); // timestamp and isActive
    check_frame(rpc.decoded,frame);
}
