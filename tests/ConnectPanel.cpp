// Android ARM64 only. The caller checks the exact Connect 10.6.6 library,
// font and icon digests before this test runs. No Java or OpenXR session.
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static void *server;

template <typename F> static F symbol(const char *name) {
    void *ptr = dlsym(server, name);
    Dl_info source{};
    if (!ptr || !dladdr(ptr, &source) ||
        !strstr(source.dli_fname, "!/lib/arm64-v8a/libstreaming_server.so")) {
        fprintf(stderr, "Missing packaged symbol %s\n", name);
        _Exit(2);
    }
    return reinterpret_cast<F>(ptr);
}

template <typename T> static T field(const void *base, int offset) {
    T value;
    memcpy(&value, static_cast<const unsigned char *>(base) + offset, sizeof(value));
    return value;
}

static int check(const char *filename, void *icon, int size) {
    // Sizes and offsets from the pinned constructor and its caller, including
    // the 32-byte prefix followed by the immediate .ttf and trailing NUL.
    alignas(16) unsigned char panel[2424]{};
    symbol<void (*)(void *)>("_ZN9ps_engine22PerformancePanelModuleC2Ev")(panel);
    const char *path = field<const char *>(panel, 128);
    if (field<size_t>(panel, 120) != 36 || !path ||
        strcmp(path, "/system/app/QPHConnect/PICOSansR.ttf")) return 3;
    symbol<void (*)(void *)>("_ZN9ps_engine22PerformancePanelModuleD2Ev")(panel);

    void *ctx = symbol<void *(*)(void *)>("_ZN5ImGui13CreateContextEP11ImFontAtlas")(nullptr);
    if (!ctx) return 4;
    void *io = symbol<void *(*)()>("_ZN5ImGui5GetIOEv")();
    void *atlas = field<void *>(io, 72);
    if (!atlas) return 5;
    auto chinese = symbol<const uint16_t *(*)(void *)>("_ZN11ImFontAtlas25GetGlyphRangesChineseFullEv");
    auto add_file = symbol<void *(*)(void *, const char *, float, const void *, const uint16_t *)>(
        "_ZN11ImFontAtlas18AddFontFromFileTTFEPKcfPK12ImFontConfigPKt");
    auto add_memory = symbol<void *(*)(void *, void *, int, float, const void *, const uint16_t *)>(
        "_ZN11ImFontAtlas20AddFontFromMemoryTTFEPvifPK12ImFontConfigPKt");
    // Verify the missing-file boundary without the invalid stock merge.
    if (add_file(atlas, "absent.ttf", 18.0f, nullptr, chinese(atlas)) ||
        field<int>(atlas, 72) != 0) return 6;
    void *base = add_file(atlas, filename, 18.0f, nullptr, chinese(atlas));
    if (!base || field<int>(atlas, 72) != 1) return 7;
    alignas(16) unsigned char config[136]{};
    symbol<void (*)(void *)>("_ZN12ImFontConfigC1Ev")(config);
    config[12] = 0;  // caller retains icon font
    config[72] = 1;  // merge onto the existing font
    const float advance = 13.0f;
    memcpy(config + 64, &advance, sizeof(advance));
    const uint16_t icons[] = {0xe005, 0xf8ff, 0};
    void *merged = add_memory(atlas, icon, size, 13.0f, config, icons);
    if (merged != base || field<int>(atlas, 72) != 1 ||
        !symbol<bool (*)(void *)>("_ZN11ImFontAtlas5BuildEv")(atlas)) return 8;
    auto glyph = symbol<const void *(*)(const void *, uint16_t)>("_ZNK6ImFont19FindGlyphNoFallbackEt");
    const uint16_t samples[] = {'V', 'R', '0', 0x6027, 0x80fd, 0x5e27, 0xf013};
    for (uint16_t c : samples) {
        if (!glyph(base, c)) {
            fprintf(stderr, "Missing glyph U+%04x\n", c);
            return 9;
        }
    }
    symbol<void (*)(void *)>("_ZN5ImGui14DestroyContextEP12ImGuiContext")(ctx);
    return 0;
}

static int run(int argc, char **argv) {
    if (argc != 3) return 1;
    server = dlopen("libstreaming_server.so", RTLD_NOW | RTLD_LOCAL);
    if (!server) { fprintf(stderr, "%s\n", dlerror()); return 2; }
    FILE *file = fopen(argv[2], "rb");
    if (!file || fseek(file, 0, SEEK_END)) return 10;
    long size = ftell(file);
    if (size <= 0 || size > 4096 * 1024 || fseek(file, 0, SEEK_SET)) return 11;
    void *icon = malloc(size);
    if (!icon || fread(icon, 1, size, file) != static_cast<size_t>(size)) return 12;
    fclose(file);
    // Recreate the context to cover a second VR entry on the host.
    for (int i = 0; i != 2; ++i) {
        int rc = check(argv[1], icon, static_cast<int>(size));
        if (rc) return rc;
    }
    free(icon);
    puts("PASS: Connect panel constructor, missing font, PICO Sans, merged icons, CJK and atlas rebuild x2");
    return 0;
}

int main(int argc, char **argv) {
    // This isolated process never registers the Android Binder service.
    // Destroy both ImGui contexts, then skip unrelated Binder global teardown.
    int rc = run(argc, argv);
    fflush(nullptr);
    _Exit(rc);
}
