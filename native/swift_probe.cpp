// Only the version function is called. No tracking service, model, or sensor is initialized here.
#include <dlfcn.h>
#include <jni.h>

#ifndef QPH_PROBE_TEST
#include <android/log.h>
#include <string>

namespace {
constexpr char kTag[] = "QPH-Swift";
constexpr char kEngine[] = "libAlgSwiftBodyPose.so";
constexpr char kSymbol[] = "_ZN11pico_sensor10getVersionEv";
using GetVersion = std::string (*)();
static_assert(sizeof(std::string) == 24, "expected Android arm64 NDK libc++");

std::string readVersion() {
    // Keep the engine mapped until the process exits. Its dependencies may own TLS.
    void* engine = dlopen(kEngine, RTLD_NOW | RTLD_LOCAL);
    if (!engine) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "%s: %s", kEngine, dlerror());
        return {};
    }
    auto getVersion = reinterpret_cast<GetVersion>(dlsym(engine, kSymbol));
    if (!getVersion) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "getVersion: %s", dlerror());
        return {};
    }
    try {
        auto version = getVersion();
        // Accept only a printable version identifier before passing bytes to NewStringUTF.
        bool printable = !version.empty() && version.size() <= 256;
        for (unsigned char c : version) printable &= c >= 32 && c <= 126;
        if (printable) return version;
        __android_log_print(ANDROID_LOG_ERROR, kTag, "Invalid engine version");
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "getVersion raised an exception");
    }
    return {};
}
}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_dev_qph_swift_Platform_engineVersion(JNIEnv* env, jclass) {
    static const std::string version = readVersion();
    return version.empty() ? nullptr : env->NewStringUTF(version.c_str());
}

#else
// Standalone Android test process. It calls the exported JNI symbol from the actual built .so.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

namespace {
char output[257];
jstring JNICALL capture(JNIEnv*, const char* version) {
    if (strlen(version) >= sizeof(output)) return nullptr;
    strcpy(output, version);
    return reinterpret_cast<jstring>(output);
}

int symbols(int argc, char** argv) {
    void* handle = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!handle) {
        fprintf(stderr, "%s\n", dlerror());
        return 8;
    }
    bool preview = !strcmp(argv[1], "libqphposes.so");
    void* stock = preview ? dlopen("libtracking.so", RTLD_NOW | RTLD_LOCAL) : nullptr;
    if (preview && !stock) return 12;
    for (int i = 2; i < argc; ++i) {
        // Resolve but never invoke unknown vendor entry points.
        void* symbol = dlsym(handle, argv[i]);
        if (!symbol) {
            fprintf(stderr, "%s\n", dlerror());
            return 9;
        }
        Dl_info info{};
        if (!dladdr(symbol, &info) || !info.dli_fname || !strstr(info.dli_fname, "!/lib/arm64-v8a/")) {
            fprintf(stderr, "Expected %s from APK, got %s\n", argv[i], info.dli_fname);
            return 10;
        }
        if (preview) {
            const char* name = argv[i];
            bool local = !strcmp(name, "PT_GetHeadTrackingData") || !strcmp(name, "PT_GetControllerData")
                    || !strcmp(name, "getFloorHeightProp") || !strcmp(name, "JNI_OnLoad")
                    || !strncmp(name, "Java_dev_qph_swift_PreviewSession_", strlen("Java_dev_qph_swift_PreviewSession_"));
            const char* expected = local ? "libqphposes.so" : "libtracking.so";
            if (strcmp(strrchr(info.dli_fname, '/') + 1, expected)) {
                fprintf(stderr, "Expected %s from %s, got %s\n", name, expected, info.dli_fname);
                return 11;
            }
            // The fallback must resolve the original implementation, never the wrapper.
            void* original = dlsym(stock, name);
            if ((local == (original == symbol)) ||
                    ((!strncmp(name,"PT_",3) || !strcmp(name,"getFloorHeightProp")) && !original)) return 12;
        }
    }
    return 0;
}
}  // namespace

int main(int argc, char** argv) {
    // The controller library starts worker threads in its constructor. Each lookup test
    // uses a separate disposable process and does not attempt vendor shutdown.
    if (argc > 2) _Exit(symbols(argc, argv));
    if (argc != 2) return 2;
    void* probe = dlopen("libqph_swift_probe.so", RTLD_NOW | RTLD_LOCAL);
    if (!probe) {
        fprintf(stderr, "%s\n", dlerror());
        return 3;
    }
    using Entry = jstring (JNICALL *)(JNIEnv*, jclass);
    auto entry = reinterpret_cast<Entry>(dlsym(probe, "Java_dev_qph_swift_Platform_engineVersion"));
    if (!entry) {
        fprintf(stderr, "%s\n", dlerror());
        return 4;
    }
    JNINativeInterface api{};
    api.NewStringUTF = capture;
    JNIEnv env{&api};
    jstring value = entry(&env, nullptr);
    if (!strcmp(argv[1], "missing")) return value == nullptr ? 0 : 5;
    if (!value || !output[0]) {
        void* engine = dlopen("libAlgSwiftBodyPose.so", RTLD_NOW | RTLD_LOCAL);
        fprintf(stderr, "%s\n", engine ? "No valid engine version" : dlerror());
        return 6;
    }
    puts(output);
    output[0] = '\0';
    if (!entry(&env, nullptr) || !output[0]) return 7;
    puts(output);
    return 0;
}
#endif
