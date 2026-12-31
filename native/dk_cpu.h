// CPU selection for the two standalone Neo3 b5902 executables only.
// Never link these SNPE entry points into the application or the XR adapter.
#pragma once
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>

namespace {
constexpr int cpu = 0, gpuMixed = 1, dsp = 2, gpuHalf = 3;
constexpr char probeName[] = "_ZN3zdl4SNPE11SNPEFactory18isRuntimeAvailableENS_8DlSystem9Runtime_tE";
constexpr char addName[] = "_ZN3zdl8DlSystem11RuntimeList3addERKNS0_9Runtime_tE";
constexpr char selectName[] = "_ZN3zdl4SNPE11SNPEBuilder19setRuntimeProcessorENS_8DlSystem9Runtime_tE";
using Query = bool(*)(int);
using Append = bool(*)(void *, const int *);
using Select = void *(*)(void *, int);
Query available;
Append append;
Select selectProcessor;

int processor(int requested) {
    return requested == dsp || requested == gpuHalf || requested == gpuMixed ? cpu : requested;
}
}  // namespace

// The vendor API uses scoped runtime enums (32-bit) passed by value or
// const reference. Never report an unavailable CPU or invent a builder result.
extern "C" bool cpuAvailable(int) asm("_ZN3zdl4SNPE11SNPEFactory18isRuntimeAvailableENS_8DlSystem9Runtime_tE");
extern "C" bool appendCpu(void *, const int *) asm("_ZN3zdl8DlSystem11RuntimeList3addERKNS0_9Runtime_tE");
extern "C" void *selectCpu(void *, int) asm("_ZN3zdl4SNPE11SNPEBuilder19setRuntimeProcessorENS_8DlSystem9Runtime_tE");

extern "C" bool cpuAvailable(int value) {
    return available && available(processor(value));
}
extern "C" bool appendCpu(void *list, const int *requested) {
    if (!append || !list || !requested) return false;
    const int selected = processor(*requested);
    if (selected != cpu || !append(list, &selected)) return false;
#ifdef QPH_DK_SELF_TEST
    puts("QPH_DK CPU_LIST");
#endif
    return true;
}
extern "C" void *selectCpu(void *builder, int requested) {
    const int selected = processor(requested);
    if (!selectProcessor || selected != cpu) _Exit(44);
    return selectProcessor(builder, selected);
}

static bool prepareCpu(void *snpe) {
    available = reinterpret_cast<Query>(dlsym(snpe, probeName));
    append = reinterpret_cast<Append>(dlsym(snpe, addName));
    selectProcessor = reinterpret_cast<Select>(dlsym(snpe, selectName));
    if (!available || available == cpuAvailable || !append || append == appendCpu ||
            !selectProcessor || selectProcessor == selectCpu) return false;
    return available(cpu);
}
