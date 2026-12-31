// Standalone, single-use Neo3 5.13.7 DK model loader. No BLE, no recorded
// device data and no pose publication. The test's CPU policy applies to
// both runtime selection and the actual SNPE builder in this process only.
#define QPH_DK_SELF_TEST
#include "dk_cpu.h"
#include "dk_inference.h"
#include "dk_sensor.h"

int main(int argc, char **argv) {
    bool changed = argc == 2 && !strcmp(argv[1], "--changed");
    bool sensors = argc == 2 && !strcmp(argv[1], "--sensors");
    if (argc != 1 && !(argc == 2 && (!strcmp(argv[1], "--control") || changed || sensors))) return 9;
    setbuf(stdout, nullptr);
    alarm(30);
    void *snpe = dlopen("libSNPE.so", RTLD_NOW | RTLD_LOCAL);
    if (!snpe) return 10;
    if (!prepareCpu(snpe)) return 11;
    if (!dk_test::observe(snpe)) return 12;
    puts("QPH_DK CPU_READY");
    void *algorithm = dlopen("libAlgSwiftTracking.so", RTLD_NOW | RTLD_LOCAL);
    if (!algorithm) return 13;
    const char *required[] = {"algLoadImuParam", "algUpdateImuPose", "algGetImuData",
        "algGetBodyTransform", "algRegisterCallback", "algSetHumanHeight", "algSetSwiftMode"};
    for (const char *name : required) if (!dlsym(algorithm, name)) return 14;
    using Operation = int(*)();
    auto init = reinterpret_cast<Operation>(dlsym(algorithm, "algInit"));
    auto release = reinterpret_cast<Operation>(dlsym(algorithm, "algRelease"));
    if (!init || !release) return 15;
    try {
        if (init() != 0) _Exit(16);
        puts("QPH_DK INITIALIZED");
        if (sensors) dk_test::sensorInput(algorithm);
        else if (argc == 2) dk_test::exercise(algorithm, changed);
        if (release() != 0) _Exit(17);
        puts("QPH_DK RELEASED");
    } catch (...) {
        _Exit(18);
    }
    // No reuse of the process or reliance on dlclose ordering across runtimes.
    _Exit(0);
}
