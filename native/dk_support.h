// Foot contact constraints for Neo3 b5902, applied in Connect's floor space.
// Never supplies a pose. Only refines a valid, freshly solved skeleton.
#pragma once
#include "dk_body_wire.h"
#include <algorithm>
#include <cmath>

namespace dk {
class FootSupport {
    struct V {
        double x,y,z;
        static V read(const double *v) { return {v[0],v[1],v[2]}; }
        V operator+(V b) const { return {x+b.x,y+b.y,z+b.z}; }
        V operator-(V b) const { return {x-b.x,y-b.y,z-b.z}; }
        V operator*(double s) const { return {x*s,y*s,z*s}; }
        double dot(V b) const { return x*b.x+y*b.y+z*b.z; }
        V cross(V b) const { return {y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x}; }
        double length() const { return std::sqrt(dot(*this)); }
        V unit() const { return *this*(1/std::max(length(),1e-12)); }
    };
    static V pos(const DkJoint &j) { return V::read(j.global.position); }

    // Preserve the twist of a segment, changing its direction by the
    // shortest rotation. The two poses differ only by a fixed space offset
    // (identity in this worker). Reject a singular half-turn.
    struct Turn {
        V v;
        double w;
        bool init(V from,V to) {
            from=from.unit();
            to=to.unit();
            double n=1+from.dot(to);
            if (n<1e-6) return false;
            w=std::sqrt(n*.5);
            v=from.cross(to)*(.5/w);
            return true;
        }
        void apply(double *q) const {
            const V r=V::read(q), u=r*w+v*q[3]+v.cross(r);
            q[3]=w*q[3]-v.dot(r);
            q[0]=u.x; q[1]=u.y; q[2]=u.z;
        }
    };
    static void move(DkJoint &j,V target) {
        const V d=target-pos(j);
        for (auto *p:{&j.local,&j.global}) {
            p->position[0]+=d.x; p->position[1]+=d.y; p->position[2]+=d.z;
        }
    }
    struct Activity {
        double speed=0, force=0;
        bool fresh=false;
        void add(const double *gyro,const double *acceleration) {
            fresh=true;
            speed=std::max(speed,V::read(gyro).length());
            force=std::max(force,std::abs(V::read(acceleration).length()-9.81));
        }
        bool quiet() const { return speed<.24 && force<.45; }
    } activity[2];
    struct Foot {
        bool held=false, levelKnown=false, fading=false;
        int64_t since=0, last=0;
        double level=0;
        V anchor{}, correction{};
    } foot[2];

    // Two-link inverse kinematics. Use the measured hip and vendor bone
    // lengths. A head position beyond the physical reach of the leg must
    // move the foot, never lengthen either bone or detach the ankle.
    static bool fit(DkBody &body,int side,V target) {
        auto &hip=body.joints[1+side], &knee=body.joints[4+side];
        auto &ankle=body.joints[7+side], &toe=body.joints[10+side];
        V h=pos(hip), k=pos(knee), a=pos(ankle), tip=pos(toe)-a;
        double upper=(k-h).length(), lower=(a-k).length(), span=tip.length();
        V goal=target-tip-h;
        double distance=goal.length();
        if (upper<.12 || lower<.12 || upper>.85 || lower>.85 || span<.03 || span>.35 ||
                distance<std::abs(upper-lower)+.01 || distance>upper+lower+.30) return false;
        V axis=goal*(1/distance);
        double reach=std::min(distance,upper+lower);
        V next=h+axis*reach;
        if ((next-a).length()<1e-7) return true;
        // Retain the vendor bend plane. Near full extension the projected
        // knee is ill-conditioned, so use the forward direction of the foot.
        V leg=(a-h).unit();
        V bend=(k-h)-leg*leg.dot(k-h);
        V forward=tip-axis*axis.dot(tip);
        bend=bend-axis*axis.dot(bend);
        if (bend.length()<.04) bend=bend+forward.unit()*(.04-bend.length());
        if (bend.length()<1e-6) return false;
        double along=(upper*upper-lower*lower+reach*reach)/(2*reach);
        V joint=h+axis*along+bend.unit()*std::sqrt(std::max(0.0,upper*upper-along*along));
        Turn thigh,shin;
        if (!thigh.init(k-h,joint-h) || !shin.init(a-k,next-joint)) return false;
        thigh.apply(hip.global.orientation); thigh.apply(hip.local.orientation);
        shin.apply(knee.global.orientation); shin.apply(knee.local.orientation);
        move(knee,joint);
        move(ankle,next);
        move(toe,next+tip);
        return true;
    }
public:
    // Accumulate every accepted IMU update, including movement between
    // paired solves. Slot order is transport order, never anatomical order.
    void sample(int slot,const double *gyro,const double *acceleration) {
        activity[slot].add(gyro,acceleration);
    }
    void apply(DkBody &body,const int (&roles)[2],bool continuous) {
        if (!activity[0].fresh || !activity[1].fresh ||
                !((roles[0]==7 && roles[1]==8) || (roles[0]==8 && roles[1]==7))) {
            *this={};
            return;
        }
        if (!continuous) { foot[0]={}; foot[1]={}; }
        const int64_t now=body.joints[0].local.hostNs;
        const bool symmetric=std::max(activity[0].speed,activity[1].speed)<.85 &&
            std::abs(activity[0].speed-activity[1].speed)<.19 &&
            std::max(activity[0].force,activity[1].force)<.45;
        for (int slot=0;slot<2;slot++) {
            const int side=roles[slot]-7;
            Foot &f=foot[side];
            const Activity &m=activity[slot];
            auto &toe=body.joints[10+side];
            const V raw=pos(toe);
            // With this vendor build 10/11 carry the contact scores scaled
            // by 1000 and bit zero of 7/8 marks contact. Use the score only
            // with motion evidence. Allow slow paired shank flexion.
            unsigned score=toe.action;
            bool contact=body.joints[7+side].action&1;
            if (score>1000 || body.joints[7+side].action>7) { f={}; continue; }
            bool plant=m.quiet() && contact && score>=760;
            if (f.held && ((!m.quiet() && !symmetric) || (score<240 && !contact))) {
                f.held=false;
                f.since=0;
            }
            const double dt=(now-f.last)*1e-9;
            if (!f.held) {
                // Never carry one stride's stance error indefinitely into
                // the next stride. Fade the bias during swing. A large
                // vertical discrepancy can be bilateral model drift even
                // when the sensors say planted: wait for a reliable landing.
                if (f.levelKnown && f.last>0) {
                    if (std::abs(raw.y-f.level)<.10) f.fading=true;
                    if (f.fading) f.correction=f.correction*std::exp(-dt*9);
                }
                if (!plant) f.since=0;
                else if (!f.since) f.since=now;
                else if (now-f.since>=75000000) {
                    f.anchor=raw+f.correction;
                    f.held=true;
                    f.fading=false;
                    // Estimate each foot's resting height from its own first
                    // confirmed stance. No hard-coded model or floor offset.
                    // A large change can be a new surface, not a slide.
                    if (!f.levelKnown || std::abs(f.anchor.y-f.level)>.13) {
                        f.level=f.anchor.y;
                        f.levelKnown=true;
                    }
                }
            }
            // Remove small accumulated landing errors at bounded speed.
            // Never apply this to an airborne foot or pin a step in X/Z.
            if (f.held && plant && f.last>0) {
                const double limit=.40*dt;
                f.anchor.y+=std::clamp(f.level-f.anchor.y,-limit,limit);
            }
            f.last=now;
            V target=f.held?f.anchor:raw+f.correction;
            if (!fit(body,side,target)) f={};
            else if (f.held) f.correction=pos(toe)-raw;
        }
        activity[0]={}; activity[1]={};
    }
};
} // namespace dk
