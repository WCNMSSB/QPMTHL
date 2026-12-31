/* Synthetic tracking only. This executable and fixtures never enter the APK. */
#include "preview.h"
#undef NDEBUG
#include <assert.h>
#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>

static const int64_t base=47000000000LL;
static PreviewSample make(int offset) {
    XrPosef head={{.5f,-.5f,.5f,-.5f},{.125f,.25f,-.75f}};
    XrPosef left={{0,0,0,1},{-.25f,-.625f,-.375f}};
    XrPosef right={{0,1,0,0},{.375f,-.125f,-.5f}};
    PreviewSample s={.ns=base+offset,.floor_y=-1.5,.hands=true,.head=head,.grip={left,right}};
    s.global[0]=(XrPosef){{0,1,0,0},{-.75f,.875f,.5f}};
    s.global[1]=(XrPosef){{0,0,0,1},{.25f,1.375f,.75f}};
    return s;
}
static void *other_reader(void *arg) {
    PreviewSample s;
    assert(preview_read(base+12,PREVIEW_HEAD,&s)==PREVIEW_AVAILABLE);
    assert(s.ns==base+12 && s.floor_y==-1. && s.first_read);
    return arg;
}
int main(int argc,char **argv) {
    PreviewSample initial=make(0),next=make(12),s;
    SwiftSixDof head;
    SwiftController gl,gr,l,r;
    if (argc==2 && !strcmp(argv[1],"--unity")) {
        // Fixed synthetic records for the offline IL2CPP instruction test.
        SwiftController hands[4];
        assert(preview_head(&initial,&head)==0);
        assert(preview_hands(&initial,hands,hands+1,hands+2,hands+3)==0);
        assert(fwrite(&initial.floor_y,sizeof(double),1,stdout)==1);
        assert(fwrite(&head,sizeof(head),1,stdout)==1);
        assert(fwrite(hands,sizeof(hands),1,stdout)==1);
        return 0;
    }
    assert(argc==1);
    next.floor_y=-1.;
    XrSpaceLocation location={.type=XR_TYPE_SPACE_LOCATION,.pose=initial.head,.locationFlags=15};
    assert(preview_location(&location));
    for (int bit=0;bit<4;bit++) {
        location.locationFlags=15^(1<<bit);
        assert(!preview_location(&location));
    }
    location.locationFlags=15;
    location.pose.position.y=NAN;
    assert(!preview_location(&location));
    location.pose=initial.head;
    location.pose.orientation.x=0;
    assert(!preview_location(&location));
    assert(preview_read(base,PREVIEW_HEAD,&s)==PREVIEW_IDLE);
    int64_t id=preview_acquire();
    float y=0;
    assert(!preview_peek_floor(id,base,&y) && isnan(y));
    assert(preview_live(id) && !preview_live(0));
    assert(preview_read(base,PREVIEW_HANDS,&s)==PREVIEW_MISSING);
    assert(preview_publish(id,&initial));
    assert(!preview_peek_floor(id,base-1,&y) && isnan(y));
    assert(!preview_peek_floor(id,base,NULL));
    uint64_t generation=preview_peek_floor(id,base,&y);
    assert(generation && y==-1.5f);
    assert(!preview_publish(id,&initial));
    assert(preview_read(base-1,PREVIEW_HEAD,&s)==PREVIEW_MISSING);
    assert(preview_read(base,PREVIEW_FLOOR,&s)==PREVIEW_AVAILABLE && s.floor_y==-1.5 && s.first_read);
    // The sampling thread publishes a new frame between two joint reads.
    assert(preview_publish(id,&next));
    // Peeking in the middle of a Unity batch sees the latest ground. Even many
    // UI reads on the same thread cannot consume a joint or a first-read flag.
    for (int i=0;i<40;i++)
        assert(preview_peek_floor(id,base+12,&y)==generation && y==-1.f);
    pthread_t reader;
    assert(!pthread_create(&reader,NULL,other_reader,NULL));
    assert(!pthread_join(reader,NULL));
    for (int i=1;i<32;i++)
        assert(preview_read(base+13,PREVIEW_FLOOR,&s)==PREVIEW_AVAILABLE && s.floor_y==-1.5 && !s.first_read);
    assert(preview_read(base+16,PREVIEW_HEAD,&s)==PREVIEW_AVAILABLE && !s.first_read);
    assert(preview_head(&s,&head)==0 && head.timestamp==base);
    assert(head.x==.125 && head.y==1.75 && head.z==-.75);
    assert(head.rx==.5 && head.ry==-.5 && head.rz==.5 && head.rw==-.5);
    assert(preview_read(base+19,PREVIEW_HANDS,&s)==PREVIEW_AVAILABLE && s.first_read);
    assert(preview_hands(&s,&gl,&gr,&l,&r)==0 && l.pose.timestamp==head.timestamp);
    assert(l.pose.x==-250 && l.pose.y==875 && l.pose.z==-375 && l.pose.rw==1);
    assert(r.pose.x==375 && r.pose.y==1375 && r.pose.z==-500 && r.pose.ry==1);
    assert(gl.pose.y==875 && gr.pose.y==1375 && gl.pose.z==500 && gr.pose.z==750);
    assert(!gl.relocation.timestamp && !l.velocity[0] && !r.pose.confidence);
    assert(preview_read(base+20,PREVIEW_HEAD,&s)==PREVIEW_AVAILABLE && s.ns==next.ns);
    assert(preview_read(next.ns+79999999,PREVIEW_HEAD,&s)==PREVIEW_AVAILABLE);
    assert(preview_peek_floor(id,next.ns+79999999,&y)==generation);
    assert(!preview_peek_floor(id,next.ns+80000000,&y) && isnan(y));
    assert(preview_read(next.ns+80000000,PREVIEW_HANDS,&s)==PREVIEW_MISSING);
    assert(preview_hands(&s,&gl,&gr,&l,&r)==-1);
    assert(!l.pose.timestamp && !r.pose.timestamp && !gl.pose.y && !gr.pose.y);
    assert(preview_head(&s,&head)==-1 && !head.timestamp && !head.rw);
    assert(preview_hands(&s,&gl,&gr,NULL,&r)==-1 && preview_head(&s,NULL)==-1);

    next=make(81000000);
    assert(preview_publish(id,&next));
    assert(preview_read(next.ns,PREVIEW_HEAD,&s)==PREVIEW_AVAILABLE);
    next.hands=false;
    next.ns++;
    assert(preview_publish(id,&next));
    assert(preview_peek_floor(id,next.ns,&y)==generation && y==-1.5f);
    next.hands=true;
    next.ns++;
    assert(preview_publish(id,&next));
    assert(preview_read(next.ns,PREVIEW_HANDS,&s)==PREVIEW_AVAILABLE && !s.hands);
    assert(preview_hands(&s,&gl,&gr,&l,&r)==-1);
    assert(preview_read(next.ns,PREVIEW_HEAD,&s)==PREVIEW_AVAILABLE && s.hands);
    preview_clear(id);
    assert(!preview_peek_floor(id,next.ns,&y) && isnan(y));
    next.ns++;
    assert(preview_publish(id,&next));
    uint64_t recovered=preview_peek_floor(id,next.ns,&y);
    assert(recovered && recovered!=generation);
    assert(preview_read(next.ns,PREVIEW_HANDS,&s)==PREVIEW_MISSING);
    assert(preview_read(next.ns,PREVIEW_HEAD,&s)==PREVIEW_AVAILABLE);
    int64_t id2=preview_acquire();
    assert(!preview_live(id) && id2!=id);
    assert(!preview_publish(id,&next) && preview_publish(id2,&next));
    assert(!preview_peek_floor(id,next.ns,&y) && isnan(y));
    assert(preview_peek_floor(id2,next.ns,&y) && y==-1.5f);
    preview_clear(id);
    preview_release(id);
    assert(preview_read(next.ns,PREVIEW_HANDS,&s)==PREVIEW_MISSING);
    assert(preview_read(next.ns,PREVIEW_HEAD,&s)==PREVIEW_AVAILABLE && s.first_read);
    next.ns++;
    next.hands=false;
    assert(preview_publish(id2,&next));
    assert(preview_read(next.ns,PREVIEW_HANDS,&s)==PREVIEW_AVAILABLE && !s.hands && !s.first_read);
    next.ns++;
    next.hands=true;
    assert(preview_publish(id2,&next));
    assert(preview_read(next.ns,PREVIEW_HANDS,&s)==PREVIEW_AVAILABLE && s.first_read);
    assert(preview_read(next.ns,PREVIEW_HANDS,&s)==PREVIEW_AVAILABLE && !s.first_read);
    next.ns++;
    next.grip[1].orientation.w=INFINITY;
    assert(!preview_publish(id2,&next));
    assert(preview_read(next.ns,PREVIEW_HANDS,&s)==PREVIEW_MISSING);
    next=make(82000000);
    next.floor_y=NAN;
    assert(!preview_publish(id2,&next));
    assert(!preview_peek_floor(id2,next.ns,&y) && isnan(y));
    next=make(83000000);
    next.floor_y=0;
    assert(preview_publish(id2,&next));
    assert(preview_peek_floor(id2,next.ns,&y) && y==0);
    preview_release(id2);
    assert(!preview_peek_floor(id2,next.ns,&y) && isnan(y));
    assert(!preview_peek_floor(0,next.ns,&y) && isnan(y));
    assert(preview_read(next.ns,PREVIEW_HEAD,&s)==PREVIEW_IDLE);
    puts("PASS Unity preview: coherent frames, units, tracking loss, validity, expiry, recenter and owner isolation");
    return 0;
}
