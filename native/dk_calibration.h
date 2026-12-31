// Wearing-calibration controller for the pinned Neo3 b5902 algorithm ABI.
// The two input slots describe transport identity, never left/right assignment.
#pragma once
#include "dk_abi.h"
#include <cmath>
#include <cstdint>

namespace dk {
struct Calibration {
    Record record;
    Stage align, segment;
    Identify identify;
    int phase = 0;
    unsigned captured[2]{};
    int roles[2]{-1,-1};
    bool completed[3]{}, calibrated = false;

    static uint32_t error(int code) {
        // The original ARM64 service uses a variable 32-bit shift.
        return code ? uint32_t(1) << (uint32_t(code) & 31) : 0;
    }

    static bool validHead(const HeadInput &head, int64_t imuTime) {
        if (head.hostNs <= 0 || imuTime <= 0 ||
                (head.hostNs > imuTime ? head.hostNs-imuTime : imuTime-head.hostNs) > 30000000)
            return false;
        double norm = 0;
        for (double v : head.position) if (!std::isfinite(v)) return false;
        for (double v : head.orientation) {
            if (!std::isfinite(v)) return false;
            norm += v*v;
        }
        return norm > 0.999 && norm < 1.001;
    }

    bool capture(int slot, const SensorInput &imu, const std::string &key, const HeadInput &head) {
        if (slot < 0 || slot > 1 || phase < 1 || phase > 3 || !record ||
                !validHead(head,imu.hostNs) || record(imu,key,head)) return false;
        if (captured[slot] != UINT32_MAX) ++captured[slot];
        return true;
    }

    uint32_t change(int next, const std::string (&keys)[2]) {
        if (next < 0 || next > 5) return UINT32_MAX;
        if (next == 4 || next == 5) {
            phase = 0;
            clear();
            return 0;
        }
        if (next == phase) return next == 0 && !calibrated ? error(7) : 0;
        const int old = phase;
        phase = next;
        calibrated = false;
        roles[0] = roles[1] = -1;
        uint32_t mask = 0;
        if (old == 1 || old == 2 || (old == 3 && next == 0)) {
            const int index = old-1;
            for (int k = 0; k < 2; ++k) {
                int result = -1;
                if (old == 1 && align) result = align(keys[k]);
                if (old == 2 && segment) result = segment(keys[k]);
                if (old == 3 && identify) result = identify(keys[k], &roles[k]);
                mask |= error(result);
                // Some vendor stages can return zero with no records. That
                // cannot qualify a real device or an unobserved wearing step.
                if (!captured[k]) mask |= error(7);
            }
            if ((old >= 2 && !completed[0]) || (old == 3 && !completed[1])) mask |= error(7);
            if (old == 3 && ((roles[0]!=7 && roles[0]!=8) || (roles[1]!=7 && roles[1]!=8) ||
                            roles[0] == roles[1])) mask |= error(4);
            completed[index] = mask == 0;
            for (int i = index+1; i < 3; ++i) completed[i] = false;
            calibrated = old == 3 && next == 0 && completed[0] && completed[1] && completed[2];
        }
        captured[0] = captured[1] = 0;
        if (next > 0) {
            for (int i = next-1; i < 3; ++i) completed[i] = false;
        }
        if (!calibrated) roles[0] = roles[1] = -1;
        return mask;
    }

    void clear() {
        calibrated = false;
        captured[0] = captured[1] = 0;
        roles[0] = roles[1] = -1;
        for (bool &done : completed) done = false;
    }
};
} // namespace dk
