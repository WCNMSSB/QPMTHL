// Pinned Connect 10.6.6. Let VideoRenderOpenXR run its notification, protobuf
// conversion, serialization and session dispatch. Substitute only the queue
// that would pass these messages to the streaming session. There is no PC.
#pragma once
// Optional local playback for tests/dk_pc.py only. The JVM passes a private
// temporary file to this test executable. No logging in the installed apps.
static FILE *playback;
static void capture(char tag,const void *data,size_t n) {
    if (!playback) return;
    uint32_t size=(uint32_t)n;
    assert(n<=16384 && fputc(tag,playback)==tag);
    assert(fwrite(&size,sizeof(size),1,playback)==1);
    if (n) assert(fwrite(data,1,n,playback)==n);
}
typedef struct { _Alignas(16) uint8_t bytes[160]; } BodyEvent;
typedef struct { uint8_t count,ids[12]; } Links;
typedef struct { size_t flags,size; const uint8_t *bytes; } NdkString;
typedef struct {
    uintptr_t vtable, render, owner;
    NdkString name, message;
} SessionTask;
_Static_assert(sizeof(SessionTask)==72,"Connect session queue layout");
static struct {
    void (*init)(BodyEvent *,void *,bool);
    void (*destroy)(BodyEvent *);
    void (*decode)(const BodyEvent *,void *);
    size_t (*size)(const BodyEvent *);
    bool (*parse)(BodyEvent *,const void *,int);
    void (*init_state)(BodyEvent *,void *,bool);
    void (*destroy_state)(BodyEvent *);
    void (*decode_state)(const BodyEvent *,Links *);
    void (*state)(void *,bool,const Links *);
    void (*joints)(void *,const void *);
    uintptr_t *render, control[4], queue[2], methods[3];
    _Alignas(16) uint8_t decoded[4096];
    unsigned count,states;
    bool calibrated;
    Links links;
    size_t min,max;
} rpc;
static size_t ndk_bytes(const NdkString *s,const uint8_t **out) {
    if (s->flags&1) {
        assert(s->bytes && s->size<(s->flags & ~(size_t)1));
        *out=s->bytes;
        return s->size;
    }
    *out=((const uint8_t *)s)+1;
    size_t n=(s->flags&255)>>1;
    assert(n<sizeof(*s)-1);
    return n;
}
// Connect takes ownership back after the callback returns. Examine the two
// copied NDK strings while they are valid. Do not retain the task or its data.
static void enqueue(void *queue,const SessionTask *const *task,int delay) {
    assert(queue==rpc.queue && !delay && task && *task);
    assert((*task)->render==(uintptr_t)rpc.render && (*task)->owner==(uintptr_t)rpc.control);
    const uint8_t *name,*wire;
    size_t len=ndk_bytes(&(*task)->name,&name), n=ndk_bytes(&(*task)->message,&wire);
    assert(len && len<128 && name[len]==0 && n<=16384);
    BodyEvent event={0};
    if (!strcmp((const char *)name,"BodyJointLocationsEvent")) {
        assert(n);
        capture('J',wire,n);
        rpc.init(&event,NULL,false);
        assert(rpc.parse(&event,wire,(int)n) && rpc.size(&event)==n);
        memset(rpc.decoded,0,sizeof(rpc.decoded));
        rpc.decode(&event,rpc.decoded);
        rpc.destroy(&event);
        if (!rpc.count || n<rpc.min) rpc.min=n;
        if (n>rpc.max) rpc.max=n;
        ++rpc.count;
    } else {
        if (strcmp((const char *)name,"UpdateBodyTrackerStateEvent"))
            fprintf(stderr,"unexpected session event %s\n",name);
        assert(!strcmp((const char *)name,"UpdateBodyTrackerStateEvent"));
        capture('S',wire,n);
        rpc.init_state(&event,NULL,false);
        assert(rpc.parse(&event,wire,(int)n));
        rpc.calibrated=event.bytes[36]!=0;
        memset(&rpc.links,0,sizeof(rpc.links));
        rpc.decode_state(&event,&rpc.links);
        rpc.destroy_state(&event);
        ++rpc.states;
    }
}
static void rpc_setup(void *lib,uintptr_t *render) {
#define RESOLVE(field,symbol) do { rpc.field=dlsym(lib,symbol); assert(rpc.field); } while(0)
    RESOLVE(init,"_ZN6ps_rpc23BodyJointLocationsEventC2EPN6google8protobuf5ArenaEb");
    RESOLVE(destroy,"_ZN6ps_rpc23BodyJointLocationsEventD1Ev");
    RESOLVE(decode,"_ZN6ps_rpc3cvt7ConvertERKNS_23BodyJointLocationsEventERN9ps_common18BodyJointLocationsE");
    RESOLVE(size,"_ZNK6ps_rpc23BodyJointLocationsEvent12ByteSizeLongEv");
    RESOLVE(parse,"_ZN6google8protobuf11MessageLite14ParseFromArrayEPKvi");
    RESOLVE(init_state,"_ZN6ps_rpc27UpdateBodyTrackerStateEventC2EPN6google8protobuf5ArenaEb");
    RESOLVE(destroy_state,"_ZN6ps_rpc27UpdateBodyTrackerStateEventD1Ev");
    RESOLVE(decode_state,"_ZN6ps_rpc3cvt7ConvertERKNS_27UpdateBodyTrackerStateEventERN9ps_common24ConnectedBodyTrackerPICOE");
    RESOLVE(state,"_ZN10ps_service17VideoRenderOpenXR28NotifyUpdateBodyTrackerStateEbRKN9ps_common24ConnectedBodyTrackerPICOE");
    RESOLVE(joints,"_ZN10ps_service17VideoRenderOpenXR28NotifyUpdateBodyTrackingDataERKN9ps_common18BodyJointLocationsE");
#undef RESOLVE
    rpc.render=render;
    // A persistent render owner, one strong reference (encoded as count-1).
    render[8/8]=(uintptr_t)render;
    render[16/8]=(uintptr_t)rpc.control;
    render[64/8]=(uintptr_t)rpc.queue;
    rpc.queue[0]=(uintptr_t)rpc.methods;
    rpc.methods[16/8]=(uintptr_t)enqueue;
}
