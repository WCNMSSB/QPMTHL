// Hash-pinned Neo3 b5902 NDK ABI. No network or on-device protocol fields.
#pragma once
#include <cstddef>
#include <cstdint>
#include <string>

namespace dk {
struct SensorInput {
    int64_t hostNs, sensorNs;
    double temperature, gyro[3], acceleration[3], magnetic[3];
};
static_assert(sizeof(std::string) == 24 && sizeof(SensorInput) == 96);
static_assert(offsetof(SensorInput, temperature) == 16 && offsetof(SensorInput, gyro) == 24);
static_assert(offsetof(SensorInput, acceleration) == 48 && offsetof(SensorInput, magnetic) == 72);

// The service passes temporary NDK strings by value at f8538, f75c0, f9928.
// The fitted and device times are signed nanoseconds (241a8 and 24370).
using LoadParameters = int (*)(const double *, std::string);
using Update = int (*)(const SensorInput &, std::string);
using Reset = int (*)(std::string);
struct HeadInput {
    int64_t hostNs;
    double position[3], orientation[4];
};
static_assert(sizeof(HeadInput) == 64 && offsetof(HeadInput, orientation) == 32);
using Record = int (*)(const SensorInput &, std::string, const HeadInput &);
using Stage = int (*)(std::string);
using Identify = int (*)(std::string, int *);

using Operation = int (*)();
} // namespace dk
