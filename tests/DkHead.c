#define _GNU_SOURCE
#include <stdint.h>
#include <time.h>
#undef NDEBUG
#include <assert.h>
#include <errno.h>
#include <math.h>
#include <stdio.h>
#include <stdatomic.h>

static int64_t boot=12000000000LL,monotonic=3000000000LL,span=20;
static int clock_reads;
static int64_t test_clock(clockid_t clock) {
    if (clock==CLOCK_MONOTONIC) return monotonic;
    assert(clock==CLOCK_BOOTTIME);
    return (++clock_reads&1)?boot:boot+span;
}
#define DK_HEAD_CLOCK test_clock
#include "dk_head.h"

#define INSTANCE ((XrInstance)1)
#define VIEW ((XrSpace)2)
#define FLOOR ((XrSpace)3)
static int64_t located_time;
static int convert_calls,locate_calls;
static XrResult convert_result=XR_SUCCESS,locate_result=XR_SUCCESS;
static XrSpaceLocationFlags flags=15;
static XrPosef pose={.orientation={0,0,0,1},.position={.25f,1.625f,-.5f}};
static pthread_mutex_t blocking_lock=PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t blocking_changed=PTHREAD_COND_INITIALIZER;
static bool block_locate,inside_locate,release_locate;
static atomic_bool handles_destroyed;
static XrResult convert(XrInstance instance,const struct timespec *time,XrTime *out) {
    assert(instance==INSTANCE);
    ++convert_calls;
    *out=(int64_t)time->tv_sec*1000000000LL+time->tv_nsec+1000;
    return convert_result;
}
static XrResult locate(XrSpace target,XrSpace base,XrTime time,XrSpaceLocation *out) {
    assert(target==VIEW && base==FLOOR && out->type==XR_TYPE_SPACE_LOCATION);
    ++locate_calls;
    assert(!atomic_load(&handles_destroyed));
    pthread_mutex_lock(&blocking_lock);
    if (block_locate) {
        inside_locate=true;
        pthread_cond_broadcast(&blocking_changed);
        while (!release_locate) pthread_cond_wait(&blocking_changed,&blocking_lock);
    }
    pthread_mutex_unlock(&blocking_lock);
    assert(!atomic_load(&handles_destroyed));
    located_time=time;
    out->locationFlags=flags;
    out->pose=pose;
    return locate_result;
}
static bool query(DkHeadSource *source,uint64_t lease,int64_t stamp,DkHeadReply *out) {
    clock_reads=0;
    return dk_head_query(source,lease,stamp,out);
}
typedef struct {
    DkHeadSource *source;
    bool accepted;
} ThreadQuery;
static void *query_thread(void *argument) {
    ThreadQuery *request=argument;
    DkHeadReply reply;
    request->accepted=query(request->source,3,boot-1000000,&reply);
    return NULL;
}
static void *close_thread(void *argument) {
    dk_head_end(argument,3);
    atomic_store(&handles_destroyed,true);
    return NULL;
}
int main(void) {
    DkHeadSource source=DK_HEAD_SOURCE_INIT;
    DkHeadReply reply;
    assert(!query(&source,1,boot,&reply));
    assert(!dk_head_begin(&source,0,INSTANCE,convert,locate));
    assert(!dk_head_begin(&source,1,INSTANCE,NULL,locate));
    assert(dk_head_begin(&source,1,INSTANCE,convert,locate));
    assert(!dk_head_begin(&source,2,INSTANCE,convert,locate));
    assert(!query(&source,1,boot,&reply));
    dk_head_publish(&source,1,VIEW,FLOOR,true,false,0);
    const int64_t stamp=boot-10000000;
    assert(query(&source,1,stamp,&reply));
    assert(reply.epoch>0 && reply.epoch<INT64_MAX && reply.bootNs==stamp);
    assert(reply.position[0]==.25 && reply.position[1]==1.625 && reply.position[2]==-.5);
    assert(reply.orientation[3]==1 && located_time==monotonic-10000000-span/2+1000);
    assert(convert_calls==1 && locate_calls==1);
    uint64_t first_epoch=reply.epoch;
    assert(!query(&source,2,stamp,&reply));
    assert(!query(&source,1,0,&reply));
    assert(!query(&source,1,boot+1,&reply));
    assert(!query(&source,1,boot-100000000,&reply));
    assert(reply.epoch==0 && reply.bootNs==0);
    span=1000001;
    assert(!query(&source,1,stamp,&reply));
    span=-1;
    assert(!query(&source,1,stamp,&reply));
    span=20;
    int64_t saved_mono=monotonic;
    monotonic=1;
    assert(!query(&source,1,stamp,&reply));
    monotonic=saved_mono;
    for (int bit=0;bit<4;bit++) {
        flags=15u & ~(1u<<bit);
        assert(!query(&source,1,stamp,&reply));
    }
    flags=15;
    pose.orientation.w=.5;
    assert(!query(&source,1,stamp,&reply));
    pose.orientation.w=NAN;
    assert(!query(&source,1,stamp,&reply));
    pose.orientation.w=1;
    pose.position.y=INFINITY;
    assert(!query(&source,1,stamp,&reply));
    pose.position.y=1.625;
    convert_result=XR_ERROR_TIME_INVALID;
    assert(!query(&source,1,stamp,&reply));
    convert_result=XR_SUCCESS;
    locate_result=XR_ERROR_SESSION_LOST;
    assert(!query(&source,1,stamp,&reply));
    locate_result=XR_SUCCESS;
    XrTime origin_time=monotonic-5000000+1000;
    dk_head_publish(&source,1,VIEW,FLOOR,false,true,origin_time);
    assert(!query(&source,1,stamp,&reply));
    dk_head_publish(&source,1,VIEW,FLOOR,true,false,origin_time);
    assert(!query(&source,1,stamp,&reply));
    const int64_t recent=boot-1000000;
    assert(query(&source,1,recent,&reply) && reply.epoch!=first_epoch);
    uint64_t reset_epoch=reply.epoch;
    dk_head_end(&source,2);
    assert(query(&source,1,recent,&reply));
    dk_head_end(&source,1);
    assert(!query(&source,1,stamp,&reply));
    assert(dk_head_begin(&source,2,INSTANCE,convert,locate));
    dk_head_publish(&source,1,VIEW,FLOOR,true,false,0);
    assert(!query(&source,2,stamp,&reply));
    dk_head_publish(&source,2,VIEW,FLOOR,true,false,0);
    assert(query(&source,2,stamp,&reply) && reply.epoch!=reset_epoch);
    assert(!query(&source,1,stamp,&reply));
    dk_head_end(&source,2);
    // Simulate session destruction racing an in-flight runtime location call.
    assert(dk_head_begin(&source,3,INSTANCE,convert,locate));
    dk_head_publish(&source,3,VIEW,FLOOR,true,false,0);
    block_locate=true;
    pthread_t querying,closing;
    ThreadQuery request={.source=&source};
    assert(pthread_create(&querying,NULL,query_thread,&request)==0);
    pthread_mutex_lock(&blocking_lock);
    while (!inside_locate) pthread_cond_wait(&blocking_changed,&blocking_lock);
    pthread_mutex_unlock(&blocking_lock);
    assert(pthread_create(&closing,NULL,close_thread,&source)==0);
    assert(pthread_mutex_trylock(&source.lock)==EBUSY && !atomic_load(&handles_destroyed));
    pthread_mutex_lock(&blocking_lock);
    release_locate=true;
    pthread_cond_broadcast(&blocking_changed);
    pthread_mutex_unlock(&blocking_lock);
    assert(pthread_join(querying,NULL)==0 && pthread_join(closing,NULL)==0);
    assert(request.accepted && atomic_load(&handles_destroyed));
    assert(!query(&source,3,boot-1000000,&reply));
    pthread_mutex_destroy(&source.lock);
    pthread_cond_destroy(&blocking_changed);
    pthread_mutex_destroy(&blocking_lock);
    puts("PASS V1 historical head time conversion, real floor coordinates, tracking flags, finite unit pose, age, recenter epoch, leases and teardown");
    return 0;
}
