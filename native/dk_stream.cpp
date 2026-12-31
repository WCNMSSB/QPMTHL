// Unprivileged, single-session sensor worker for the Quest 3 DK port.
// Only the private pipes of the tracker process. No discovery, persisted
// identifiers, invented factory data, or synthetic input.
#include "dk_cpu.h"
#include "dk_abi.h"
#include "dk_body.h"
#include <cerrno>
#include <cmath>
#include <cstring>
#include <fcntl.h>
#include <signal.h>
#include <type_traits>

// In this dedicated process the pinned SNPE CPU backend sizes two separate
// inference pools using libc++'s concurrency hint. Eight workers per pool
// contend with one another and the VR client. Keep the hint local to this
// executable, without changing affinity, priority or the system runtime.
extern "C" unsigned dkWorkerConcurrency() asm("_ZNSt6__ndk16thread20hardware_concurrencyEv");
extern "C" unsigned dkWorkerConcurrency() {
    return sysconf(_SC_NPROCESSORS_ONLN)==1 ? 1u : 2u;
}

namespace {
constexpr unsigned char READY = 0x70, STOP = 0x7e;
using namespace dk;
using Factory = double[36];
static_assert(sizeof(Factory) == 288 && std::is_trivially_copyable<SensorInput>::value);

bool receive(void *target, size_t length) {
    auto bytes = static_cast<unsigned char *>(target);
    while (length) {
        const ssize_t n = read(STDIN_FILENO, bytes, length);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return false;
        bytes += n;
        length -= static_cast<size_t>(n);
    }
    return true;
}
bool report(int fd, unsigned char value) {
    ssize_t n;
    do { n = write(fd, &value, 1); } while (n < 0 && errno == EINTR);
    return n == 1;
}
bool sendBody(int fd,const DkBody &value) {
    const auto *ptr=reinterpret_cast<const unsigned char *>(&value);
    size_t left=sizeof(value);
    while (left) {
        ssize_t n=write(fd,ptr,left);
        if (n<0 && errno==EINTR) continue;
        if (n<=0) return false;
        ptr+=n;
        left-=static_cast<size_t>(n);
    }
    return true;
}
bool replyStage(int fd, uint32_t mask, const Calibration &calibration) {
    // Explicit little-endian fields; no native padding or C++ objects cross pipes.
    unsigned char out[15] = {0x60};
    auto put = [&](int at, uint32_t value) {
        for (int n = 0; n < 4; ++n) out[at+n] = (value >> (8*n)) & 255;
    };
    put(1,mask);
    out[5] = calibration.phase;
    out[6] = calibration.calibrated;
    put(7,static_cast<uint32_t>(calibration.roles[0]));
    put(11,static_cast<uint32_t>(calibration.roles[1]));
    for (unsigned char byte : out) if (!report(fd,byte)) return false;
    return true;
}

bool parameters(const Factory &f) {
    // SW097 can leave the last 12 words erased. The original loader checks
    // index 24 for NaN after loading both mandatory banks. Match only the
    // exact ARM64-widened all-FF marker, never an arbitrary non-finite input.
    auto erased = [](double d) {
        uint64_t bits;
        memcpy(&bits, &d, sizeof(bits));
        return bits == 0xffffffffe0000000ULL;
    };
    const bool optional = erased(f[24]);
    unsigned present = 0;
    for (unsigned i = 0; i < 36; ++i) {
        const double d = f[i];
        if (optional && i >= 24) {
            if (!erased(d)) return false;
        } else {
            if (!std::isfinite(d) || d != static_cast<double>(static_cast<float>(d))) return false;
            if (d != 0) present |= 1u << (i / 12);
        }
    }
    return optional ? present == 3 : present != 0;
}
bool valid(const SensorInput &s, int64_t host, int64_t sensor) {
    if (s.hostNs <= host || s.sensorNs < 0 || s.sensorNs <= sensor ||
            s.sensorNs % 10000 || !std::isfinite(s.temperature) ||
            s.temperature < -223 || s.temperature > 273) return false;
    for (int k = 0; k < 3; ++k) {
        if (!(std::abs(s.gyro[k]) <= 35.0 && std::abs(s.acceleration[k]) <= 157.0 &&
              std::abs(s.magnetic[k]) <= 3200.0)) return false;
    }
    return true;
}

// Values are the actual return status of each required step, never a
// calibration claim. A response to an update requires algUpdateImuPose == 0.
int stream(int fd, void *lib, const Factory (&factory)[2]) {
    auto load = reinterpret_cast<LoadParameters>(dlsym(lib, "algLoadImuParam"));
    auto update = reinterpret_cast<Update>(dlsym(lib, "algUpdateImuPose"));
    auto reset = reinterpret_cast<Reset>(dlsym(lib, "algResetTracker"));
    auto init = reinterpret_cast<Operation>(dlsym(lib, "algInit"));
    auto release = reinterpret_cast<Operation>(dlsym(lib, "algRelease"));
    auto logs = reinterpret_cast<void (*)(int)>(dlsym(lib, "algEnableAdbLogs"));
    Calibration calibration{
        reinterpret_cast<Record>(dlsym(lib,"algRecordImuData")),
        reinterpret_cast<Stage>(dlsym(lib,"algAlignImu2HMD")),
        reinterpret_cast<Stage>(dlsym(lib,"algCalibI2SPose")),
        reinterpret_cast<Identify>(dlsym(lib,"algIdentifyImuRole"))};
    if (!load || !update || !reset || !init || !release || !logs ||
            !calibration.record || !calibration.align || !calibration.segment || !calibration.identify) return 20;
    if (init()) return 21;
    logs(0);
    BodySolver solver;
    if (!solver.init(lib)) return 37;
    const std::string slot[2] = {"input-a","input-b"};
    int active = 0, code = 0;
    while (active < 2) {
        if (load(factory[active], slot[active])) { code = 22; break; }
        ++active;
    }
    int64_t host[2]{0,0}, sensor[2]{-1,-1};
    if (!code && !report(fd, READY)) code = 23;
    while (!code) {
        alarm(8);
        unsigned char tag;
        if (!receive(&tag, 1)) { code = 24; break; }
        if (!tag) break;
        if (tag == 0x20) {
            unsigned char next;
            if (!receive(&next,1) || next > 5) { code = 33; break; }
            // A new standing sequence and cancellation must not inherit a
            // previous role, vendor capture buffer or wearing calibration.
            if ((next == 1 && calibration.phase != 1) || next >= 4) {
                for (int k = 0; k < 2; ++k) {
                    if (reset(slot[k]) || load(factory[k],slot[k])) { code = 34; break; }
                }
                calibration.phase = 0;
                calibration.clear();
                if (code) break;
            }
            if (next!=0 || !calibration.calibrated) solver.clear();
            uint32_t mask = calibration.change(next,slot);
            if (!replyStage(fd,mask,calibration)) code = 35;
            continue;
        }
        if (tag==0x21) {
            unsigned char cm;
            auto height=reinterpret_cast<int (*)(float,float,float)>(dlsym(lib,"algSetHumanHeight"));
            if (host[0] || host[1] || !height || !receive(&cm,1) || cm<100 || cm>250 ||
                    height(cm,-1.0f,-1.0f) || !report(fd,0x63)) code=40;
            continue;
        }
        if (tag==0x32) {
            // The VR client or its tracked XR poses disappeared. Preserve
            // IMU consumption watermarks and wearing calibration only.
            solver.clear();
            if (!report(fd,0x65)) code=39;
            continue;
        }
        if (tag==0x30 || tag==0x31) {
            DkMotion motion;
            DkBody result;
            if (!receive(&motion,sizeof(motion))) { code=38; break; }
            bool ready=solver.solve(motion,calibration,host,result,tag==0x31);
            if (tag==0x31) {
                if (!report(fd,ready?0x64:0x62)) code=39;
                continue;
            }
            if (!ready) solver.clear();
            if (!report(fd,ready?0x61:0x62) || (ready && !sendBody(fd,result))) code=39;
            continue;
        }
        const bool withHead = tag == 0x11 || tag == 0x12;
        if (tag != 1 && tag != 2 && !withHead) { code = 25; break; }
        const int k = (tag & 15)-1;
        SensorInput data;
        if (!receive(&data, sizeof(data)) || !valid(data,host[k],sensor[k])) { code = 26; break; }
        HeadInput head;
        if (withHead && (!receive(&head,sizeof(head)) || !Calibration::validHead(head,data.hostNs))) {
            code = 36;
            break;
        }
        // Match the stock service's record-before-update order. Failed records
        // are not counted; a successful IMU update alone is not a capture.
        bool recorded=false;
        if (withHead) {
            fromXr(head);
            recorded=calibration.capture(k,data,slot[k],head);
        }
        if (update(data, slot[k])) { code = 27; break; }
        if (calibration.calibrated) solver.sample(k,data);
        host[k] = data.hostNs;
        sensor[k] = data.sensorNs;
        if (!report(fd, withHead && !recorded ? 0x40+k+1 : 0x40+tag)) { code = 28; break; }
    }
    alarm(5);
    while (active) if (reset(slot[--active])) code = 29;
    if (release()) code = 30;
    if (!code && !report(fd, STOP)) code = 31;
    return code;
}

int session() {
    alarm(30);
    // Preserve a single binary acknowledgement channel, even if a vendor
    // dependency writes informational messages during dlopen or teardown.
    int fd = fcntl(STDOUT_FILENO, F_DUPFD_CLOEXEC, 3);
    int sink = open("/dev/null", O_WRONLY | O_CLOEXEC);
    if (fd < 0 || sink < 0 || dup2(sink, STDOUT_FILENO) < 0 || dup2(sink, STDERR_FILENO) < 0) return 9;
    close(sink);
    signal(SIGPIPE, SIG_IGN);
    unsigned char header[4];
    Factory factory[2]{};
    if (!receive(header, sizeof(header)) || memcmp(header, "QDK2", 4) ||
            !receive(factory, sizeof(factory)) || !parameters(factory[0]) || !parameters(factory[1]))
        return 10;
    void *snpe = dlopen("libSNPE.so", RTLD_NOW | RTLD_LOCAL);
    if (!snpe || !prepareCpu(snpe)) return 11;
    void *lib = dlopen("libAlgSwiftTracking.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) return 12;
    return stream(fd, lib, factory);
}
} // namespace

int main(int argc, char **) {
    if (argc != 1) return 8;
    try { _Exit(session()); }
    catch (...) { _Exit(32); }
}
