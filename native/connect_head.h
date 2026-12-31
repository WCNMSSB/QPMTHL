// A historical runtime query for the IMU's fitted CLOCK_BOOTTIME timestamp.
// No estimated pose, replay, head model or rendering change is involved.
typedef XrResult (*HeadTimeConvert)(XrInstance,const struct timespec *,XrTime *);
typedef struct {
    uint64_t epoch;
    int64_t bootNs;
    double position[3], orientation[4]; // Algorithm order is x,y,z,w.
} ConnectHead;
_Static_assert(sizeof(ConnectHead)==72,"private head reply layout");

static int64_t head_ns(clockid_t clock) {
    struct timespec t;
    if (clock_gettime(clock,&t)) return -1;
    return (int64_t)t.tv_sec*1000000000LL+t.tv_nsec;
}

static bool __attribute__((unused)) connect_head(int64_t stamp,ConnectHead *out) {
    if (!out) return false;
    memset(out,0,sizeof(*out));
    if (stamp<=0 || !(__atomic_load_n(&enabled_features,__ATOMIC_ACQUIRE)&HEAD_CLOCK)) return false;
    pthread_mutex_lock(&head_query_lock);
    pthread_mutex_lock(&stereo_lock);
    XrInstance instance=xr.instance;
    XrSpace view=xr.view, floor=xr.floor;
    uint64_t epoch=xr.epoch;
    bool active=xr.session && (xr.state==XR_SESSION_STATE_FOCUSED || xr.state==XR_SESSION_STATE_VISIBLE);
    pthread_mutex_unlock(&stereo_lock);
    bool valid=false;
    if (instance && view && floor && active && real_xrGetInstanceProcAddr && real_xrLocateSpace) {
        PFN_xrVoidFunction fn=NULL;
        if (real_xrGetInstanceProcAddr(instance,"xrConvertTimespecTimeToTimeKHR",&fn)==XR_SUCCESS && fn) {
            // Android elapsedRealtimeNanos includes suspend, OpenXR's timespec
            // conversion uses MONOTONIC. Measure their offset for each query;
            // never persist an offset across a headset sleep/wake cycle.
            int64_t b0=head_ns(CLOCK_BOOTTIME), mono=head_ns(CLOCK_MONOTONIC), b1=head_ns(CLOCK_BOOTTIME);
            if (b0>0 && mono>0 && b1>=b0 && b1-b0<=1000000 && stamp<=b0 && b1-stamp<=100000000) {
                int64_t t=mono-(b0+(b1-b0)/2-stamp);
                struct timespec time={.tv_sec=t/1000000000LL,.tv_nsec=t%1000000000LL};
                XrTime xrTime=0;
                XrSpaceLocation location={.type=XR_TYPE_SPACE_LOCATION};
                const XrSpaceLocationFlags flags=XR_SPACE_LOCATION_POSITION_VALID_BIT |
                    XR_SPACE_LOCATION_ORIENTATION_VALID_BIT | XR_SPACE_LOCATION_POSITION_TRACKED_BIT |
                    XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT;
                if (t>0 && ((HeadTimeConvert)fn)(instance,&time,&xrTime)==XR_SUCCESS && xrTime>0 &&
                        real_xrLocateSpace(view,floor,xrTime,&location)==XR_SUCCESS &&
                        (location.locationFlags&flags)==flags && usable_pose(location.pose)) {
                    XrPosef p=location.pose;
                    pthread_mutex_lock(&stereo_lock);
                    valid=epoch==xr.epoch && instance==xr.instance && view==xr.view && floor==xr.floor &&
                        (xr.state==XR_SESSION_STATE_FOCUSED || xr.state==XR_SESSION_STATE_VISIBLE);
                    pthread_mutex_unlock(&stereo_lock);
                    if (valid) *out=(ConnectHead){epoch,stamp,{p.position.x,p.position.y,p.position.z},
                        {p.orientation.x,p.orientation.y,p.orientation.z,p.orientation.w}};
                }
            }
        }
    }
    pthread_mutex_unlock(&head_query_lock);
    return valid;
}

#ifdef __ANDROID__
JNIEXPORT jbyteArray JNICALL Java_dev_qph_connect_BodyState_locateHead(JNIEnv *env,jclass cls,jlong stamp) {
    (void)cls;
    ConnectHead head;
    if (!connect_head(stamp,&head)) return NULL;
    jbyteArray result=(*env)->NewByteArray(env,sizeof(head));
    if (result) (*env)->SetByteArrayRegion(env,result,0,sizeof(head),(const jbyte *)&head);
    return result;
}
#endif

// V1 bodies use the same actual floor reference as the streamed camera.
static uint64_t body_epoch(void) {
    pthread_mutex_lock(&stereo_lock);
    uint64_t epoch=xr.session && xr.floor && xr.view && (xr.state==XR_SESSION_STATE_VISIBLE ||
            xr.state==XR_SESSION_STATE_FOCUSED) ? xr.epoch : 0;
    pthread_mutex_unlock(&stereo_lock);
    return epoch;
}

static bool motion_sample(XrSpace space,XrSpace floor,XrTime time,int64_t stamp,
                          DkPose *pose,double *accel) {
    // Use the runtime's actual history for derivatives. No integration of an
    // IMU into a head or hand pose, and no copying an absent controller.
    const XrTime delta=12000000;
    const double dt=0.012;
    XrPosef p[3];
    XrSpaceLocationFlags need=XR_SPACE_LOCATION_POSITION_TRACKED_BIT |
        XR_SPACE_LOCATION_POSITION_VALID_BIT | XR_SPACE_LOCATION_ORIENTATION_TRACKED_BIT |
        XR_SPACE_LOCATION_ORIENTATION_VALID_BIT;
    if (time<=2*delta) return false;
    for (int i=0;i<3;i++) {
        XrSpaceLocation location={.type=XR_TYPE_SPACE_LOCATION};
        if (real_xrLocateSpace(space,floor,time-i*delta,&location)!=XR_SUCCESS ||
                (location.locationFlags&need)!=need || !usable_pose(location.pose)) return false;
        p[i]=location.pose;
    }
    XrQuaternionf a=p[0].orientation;
    *pose=(DkPose){stamp,{p[0].position.x,p[0].position.y,p[0].position.z},{a.x,a.y,a.z,a.w}};
    accel[0]=(p[0].position.x-2.0*p[1].position.x+p[2].position.x)/(dt*dt);
    accel[1]=(p[0].position.y-2.0*p[1].position.y+p[2].position.y)/(dt*dt);
    accel[2]=(p[0].position.z-2.0*p[1].position.z+p[2].position.z)/(dt*dt);
    return dk_pose_valid(pose,stamp);
}

static bool __attribute__((unused)) connect_motion(int64_t stamp,DkMotion *out) {
    if (!out) return false;
    memset(out,0,sizeof(*out));
    if (stamp<=0 || !(__atomic_load_n(&enabled_features,__ATOMIC_ACQUIRE)&HEAD_CLOCK)) return false;
    bool valid=false;
    pthread_mutex_lock(&head_query_lock);
    pthread_mutex_lock(&stereo_lock);
    XrInstance instance=xr.instance;
    XrSession session=xr.session;
    XrSpace floor=xr.floor, spaces[3]={xr.view,XR_NULL_HANDLE,XR_NULL_HANDLE};
    uint64_t epoch=xr.epoch;
    pthread_mutex_unlock(&stereo_lock);
    if (!epoch || body_epoch()!=epoch || !instance || !real_xrLocateSpace ||
            !real_xrStringToPath || !real_xrGetInstanceProcAddr) goto done;
    XrPath left=0,right=0;
    if (real_xrStringToPath(instance,"/user/hand/left",&left)!=XR_SUCCESS ||
            real_xrStringToPath(instance,"/user/hand/right",&right)!=XR_SUCCESS || !left || !right ||
            left==right) goto done;
    pthread_mutex_lock(&grip_lock);
    if (touch.bound && touch.session==session) for (int i=0;i<2;i++) {
        if (touch.sub[i]==left) spaces[1]=touch.hands[i].grip;
        if (touch.sub[i]==right) spaces[2]=touch.hands[i].grip;
    }
    pthread_mutex_unlock(&grip_lock);
    if (!spaces[1] || !spaces[2] || spaces[1]==spaces[2]) goto done;
    PFN_xrVoidFunction fn=NULL;
    if (real_xrGetInstanceProcAddr(instance,"xrConvertTimespecTimeToTimeKHR",&fn)!=XR_SUCCESS || !fn)
        goto done;
    int64_t b0=head_ns(CLOCK_BOOTTIME), mono=head_ns(CLOCK_MONOTONIC), b1=head_ns(CLOCK_BOOTTIME);
    if (b0<=0 || mono<=0 || b1<b0 || b1-b0>1000000 || stamp>b0 || b1-stamp>100000000) goto done;
    int64_t latest=b0+(b1-b0)/2;
    for (int group=0;group<2;group++) {
        int64_t boot=group?latest:stamp;
        int64_t t=mono-(latest-boot);
        struct timespec ts={.tv_sec=t/1000000000LL,.tv_nsec=t%1000000000LL};
        XrTime time=0;
        if (t<=0 || ((HeadTimeConvert)fn)(instance,&ts,&time)!=XR_SUCCESS) goto done;
        for (int k=0;k<3;++k) {
            int j=group*3+k;
            if (!motion_sample(spaces[k],floor,time,boot,&out->poses[j],
                               out->acceleration[j])) goto done;
        }
    }
    valid=body_epoch()==epoch;
    if (valid) out->epoch=epoch;
done:
    pthread_mutex_unlock(&head_query_lock);
    if (!valid) memset(out,0,sizeof(*out));
    return valid;
}

#ifdef __ANDROID__
JNIEXPORT jbyteArray JNICALL Java_dev_qph_connect_BodyState_locateMotion(JNIEnv *env,jclass cls,jlong stamp) {
    (void)cls;
    DkMotion motion;
    if (!connect_motion(stamp,&motion)) {
        body_tracking_lost();
        return NULL;
    }
    jbyteArray result=(*env)->NewByteArray(env,sizeof(motion));
    if (result) (*env)->SetByteArrayRegion(env,result,0,sizeof(motion),(const jbyte *)&motion);
    return result;
}
#endif
