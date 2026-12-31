// Local self-test only. These entry points and sizes are for the hash-pinned
// Neo3 b5902 pair. No input from a tracker, calibration store or another app.
#pragma once
#include <atomic>
#include <math.h>
#include <string.h>
#include <vector>
#include "dk_rotation.h"

namespace dk_test {
using Vec = std::vector<float>;
static_assert(sizeof(Vec) == 24 && sizeof(float) == 4, "Requires arm64 NDK libc++");
using Instance = void *(*)();
using SetMode = int (*)(int);
using Feed = void (*)(void *, const Vec &, const Vec &, double);
using FeedWithPositions = void (*)(void *, const Vec &, const Vec &, const Vec &, double);
using Run = int (*)(void *, void *, int, double);
using Read = void (*)(void *, Vec &, Vec &, double &);
using Execute = bool (*)(void *, const void *, const void *);

#define DK_SNPE_EXECUTE "_ZN3zdl4SNPE4SNPE7executeERKNS_8DlSystem13UserBufferMapES5_"
static Execute execute;
static std::atomic<unsigned> successes{0}, failures{0};

// Count actual SNPE completions without accessing either buffer map. The
// runner's scheduling return value alone is insufficient for this test.
extern "C" bool countInference(void *, const void *, const void *) asm(DK_SNPE_EXECUTE);
extern "C" bool countInference(void *engine, const void *inputs, const void *outputs) {
    if (!execute) _Exit(50);
    const bool ok = execute(engine, inputs, outputs);
    if (ok) ++successes;
    else ++failures;
    return ok;
}

static bool observe(void *snpe) {
    execute = reinterpret_cast<Execute>(dlsym(snpe, DK_SNPE_EXECUTE));
    return execute && execute != countInference;
}
#undef DK_SNPE_EXECUTE

// Matching call sites in libAlgSwiftTracking.so: 2c424..2c51c allocate
// 12,36,216,4 floats. Mode 1 prepends two 3+9 inputs and supplies 6+3
// positions. 2f0f8 / 2f164 submit, 2f25c schedules, 2f298 copies results.
static void exercise(void *lib, bool changed) {
    auto instance = reinterpret_cast<Instance>(dlsym(lib,
        "_ZN11pico_sensor17AsyncPicoNNRunner11getInstanceEv"));
    auto setMode = reinterpret_cast<SetMode>(dlsym(lib, "algSetSwiftMode"));
    auto feed = reinterpret_cast<Feed>(dlsym(lib,
        "_ZN11pico_sensor10BaseRunner16setLatestImuDataERKNSt6__ndk16vectorIfNS1_9allocatorIfEEEES7_d"));
    auto feedPositions = reinterpret_cast<FeedWithPositions>(dlsym(lib,
        "_ZN11pico_sensor10BaseRunner16setLatestImuDataERKNSt6__ndk16vectorIfNS1_9allocatorIfEEEES7_S7_d"));
    auto run = reinterpret_cast<Run>(dlsym(lib,
        "_ZN11pico_sensor17AsyncPicoNNRunner3runEPS0_id"));
    auto read = reinterpret_cast<Read>(dlsym(lib,
        "_ZN11pico_sensor10BaseRunner15getLatestResultERNSt6__ndk16vectorIfNS1_9allocatorIfEEEES6_Rd"));
    if (!instance || !setMode || !feed || !feedPositions || !run || !read) _Exit(51);
    unsigned completed = 0;
    for (int mode = 0; mode < 2; ++mode) {
        // algInit leaves the runner in mode 0. Never reuse a pointer across
        // algSetSwiftMode, which replaces the original singleton.
        if (mode && setMode(mode) != 0) _Exit(52);
        void *runner = instance();
        if (!runner) _Exit(53);
        const int count = mode ? 6 : 4;
        Vec accel(count*3), rotations(count*9), positions(9), matrices(216), aux(4);
        for (int i = 0; i < count; ++i)
            for (int j = 0; j < 3; ++j) rotations[9*i+4*j] = 1.0f;
        double returned = -1;
        for (int i = 1; i <= 8; ++i) {
            // Both fresh processes use the same synthetic clock and history.
            // Only one component differs in the last four scheduled frames.
            const double stamp = 1000000.0 + i * 33333.0;
            accel[0] = changed && i >= 5 ? 1.5f : 0.0f;
            if (mode) feedPositions(runner, accel, rotations, positions, stamp);
            else feed(runner, accel, rotations, stamp);
            int status = run(runner, runner, i, stamp);
            // Startup or a still-busy worker can decline to schedule.
            // Keep the same input and timestamp until accepted. Never run an
            // accepted frame twice or count a late result from an older step.
            for (int attempt = 0; status == 0 && attempt < 500; ++attempt) {
                usleep(2000);
                status = run(runner, runner, i, stamp);
            }
            if (status != 1) _Exit(54);
            ++completed;
            for (int attempt = 0; attempt < 1000; ++attempt) {
                usleep(1000);
                read(runner, matrices, aux, returned);
                if (returned == stamp) break;
            }
            if (returned != stamp || successes.load() != completed || failures.load()) _Exit(55);
            double summary = 0;
            if (!dk_check_rotations(matrices.data(), matrices.size(), aux.data(), aux.size(), &summary)) _Exit(56);
            // A single weighted sum is enough to compare deterministic test
            // sequences across processes. Never emit matrices or raw tensors.
            printf("QPH_DK RESULT %d %d %.12f\n", mode, i, summary);
        }
    }
    printf("QPH_DK EXECUTED %u\n", completed);
}
} // namespace dk_test
