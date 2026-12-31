// Standalone Neo3 b5902 test. Only accepts the synthetic test sequence
// produced by tests/DkSensorVectors.java, including its two distinct clocks.
#pragma once
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <string>

#include "dk_abi.h"

namespace dk_test {
using namespace dk;
// For an unassigned role this writes zeroes at bytes 8..95 in two records,
// leaving their first 8 bytes untouched. Do not treat a zero status as data.
struct Readback {
    uint64_t prefix;
    unsigned char rest[88];
};
static_assert(sizeof(Readback) == 96);
using QueryRole = int (*)(unsigned, Readback *, Readback *);

// f7724..f7790 picks the nearer of two matching head records before
// f7850. Here all head times coincide with synthetic IMU times. A static,
// identical pair is a negative control, never a way to calibrate a user.
static void checkCapture(void *lib, Update update, const std::string (&keys)[2]) {
    auto record = reinterpret_cast<Record>(dlsym(lib, "algRecordImuData"));
    auto align = reinterpret_cast<Stage>(dlsym(lib, "algAlignImu2HMD"));
    auto segment = reinterpret_cast<Stage>(dlsym(lib, "algCalibI2SPose"));
    auto identify = reinterpret_cast<Identify>(dlsym(lib, "algIdentifyImuRole"));
    if (!record || !align || !segment || !identify) _Exit(78);
    int64_t t = 110000000000LL;
    const int lengths[] = {30, 99, 100, 101, 600, 600, 600};
    for (int phase = 0; phase < 7; ++phase) {
        for (int i = 0; i < lengths[phase]; ++i) {
            t += phase == 0 ? 100000000LL : 5000000LL;
            const HeadInput head{t,{0,1.72,0},{0,0,0,1}};
            for (int k = 0; k < 2; ++k) {
                const SensorInput frame{t,t-100000000000LL+k*1000000000LL,
                                        25,{0,0,0},{0,0,9.81},{20,0,40}};
                if (record(frame, keys[k], head) || update(frame, keys[k])) _Exit(79);
            }
        }
        for (const auto &key : keys) {
            if (phase < 5) {
                // 63fa0..63fc4 are count gates. The orientation in this
                // fixture fails the later check, as expected (642d0).
                const int expected[] = {7, 7, 1, 2, 2};
                if (align(key) != expected[phase]) _Exit(80);
            } else if (phase == 5) {
                // Exercise this call separately even after a failed first
                // step. No single-stage status qualifies the whole sequence.
                if (segment(key) != 0) _Exit(81);
            } else {
                int role = -1;
                if (identify(key, &role) != 4) _Exit(82);
            }
        }
    }
    puts("QPH_DK CAPTURE 30 99 100 101 STATIC_REJECTED");
}

static void sensorInput(void *lib) {
    auto load = reinterpret_cast<LoadParameters>(dlsym(lib, "algLoadImuParam"));
    auto update = reinterpret_cast<Update>(dlsym(lib, "algUpdateImuPose"));
    auto reset = reinterpret_cast<Reset>(dlsym(lib, "algResetTracker"));
    auto query = reinterpret_cast<QueryRole>(dlsym(lib, "algGetImuData"));
    if (!load || !update || !reset || !query) _Exit(60);
    const std::string keys[2] = {"unit-a", "unit-b"};
    double params[2][36], pending[36];
    auto add = [&](int k) {
        if (fread(params[k], sizeof(double), 36, stdin) != 36) _Exit(61);
        for (int j = 0; j < 36; ++j) {
            const int pos = j % 12;
            if (params[k][j] != (pos == 0 || pos == 4 || pos == 8 ? 1.0 : 0.0)) _Exit(62);
        }
        if (load(params[k], keys[k]) != 0) _Exit(63);
    };
    add(0);
    add(1);
    for (int i = 0; i < 1000; ++i) {
        if (i == 500) {
            if (reset(keys[0]) != 0) _Exit(64);
            // Do not load its next block until the other input is accepted.
        }
        if (i == 500 && fread(pending, sizeof(double), 36, stdin) != 36) _Exit(65);
        SensorInput data[2];
        if (fread(data, sizeof(SensorInput), 2, stdin) != 2) _Exit(66);
        for (int k = 0; k < 2; ++k) {
            const auto &d = data[k];
            const int64_t host = 100000000000LL + i*5000000LL + k*100000LL;
            const int ticks = k ? 300000+i*500 : (i<500 ? 16700000+i*500 : 10000+(i-500)*500);
            const double g = 0.001065264417860243, a = 0.0047900390625;
            if (d.hostNs < host-1 || d.hostNs > host+1 || d.sensorNs != ticks*10000LL ||
                    d.temperature != 25 || d.gyro[0] != (2*k-1)*g || d.gyro[1] != 2*g ||
                    d.gyro[2] != -3*g || d.acceleration[0] != 0 || d.acceleration[1] != a ||
                    d.acceleration[2] != 2048*a || d.magnetic[0] != 205/10.24 ||
                    d.magnetic[1] != 0 || d.magnetic[2] != 410/10.24) _Exit(67);
        }
        if (i == 500) {
            if (update(data[0], keys[0]) != 5 || update(data[1], keys[1]) != 0) _Exit(68);
            if (memcmp(params[0], pending, sizeof(pending)) || load(pending, keys[0]) != 0) _Exit(69);
            if (update(data[0], keys[0]) != 0) _Exit(70);
        } else {
            for (int k = 0; k < 2; ++k)
                if (update(data[k], keys[k]) != 0) _Exit(71);
        }
    }
    if (fgetc(stdin) != EOF || ferror(stdin)) _Exit(72);
    printf("QPH_DK INPUT 2000 RESET 1 REJECTED 1\n");
    for (unsigned role = 0; role < 24; ++role) {
        Readback first, second;
        memset(&first, 0x55, sizeof(first));
        memset(&second, 0x55, sizeof(second));
        if (query(role, &first, &second) != 0) _Exit(73);
        for (const auto *out : {&first, &second}) {
            if (out->prefix != UINT64_C(0x5555555555555555)) _Exit(74);
            for (unsigned char b : out->rest) if (b) _Exit(75);
        }
    }
    Readback a{}, b{};
    if (query(24, &a, &b) != 4 || successes.load() || failures.load()) _Exit(76);
    puts("QPH_DK UNASSIGNED 24 EXECUTED 0");
    checkCapture(lib, update, keys);
    // After a failed identification the library can still put nonzero
    // IMU data in role 0. Never regard a successful read as a wear result.
    if (query(0, &a, &b) || successes.load() || failures.load()) _Exit(83);
    int64_t tickA = 0, tickB = 0;
    memcpy(&tickA, a.rest, sizeof(tickA));
    memcpy(&tickB, b.rest, sizeof(tickB));
    if (tickA <= 0 || tickB <= 0) _Exit(84);
    puts("QPH_DK REJECTED_WITH_DATA");
    // algRelease rejects a nonempty tracker set (34010). As in the stock
    // disconnect path, reset each active input before releasing the library.
    if (reset(keys[0]) || reset(keys[1])) _Exit(77);
    puts("QPH_DK DETACHED 2");
}
} // namespace dk_test
