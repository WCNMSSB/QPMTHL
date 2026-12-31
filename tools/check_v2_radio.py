"""Compare the radio interfaces in two pinned, local OTAs. No ADB or hardware access."""
import argparse
import hashlib
from pathlib import Path
import re
import struct
import subprocess
import tempfile
from zipfile import ZipFile, ZIP_STORED

if __package__:
    from .check_v2 import QUEST_FILES
    from .pico_stack import Partition, SERVICES, payload, sha
    from .swift import fields, one
else:
    from check_v2 import QUEST_FILES
    from pico_stack import Partition, SERVICES, payload, sha
    from swift import fields, one

ROOT = Path(__file__).resolve().parents[1]
QUEST_META = "e10dcd0a3d3c4a6ce539f74e744ee43c90b792a095af4fd24c57ad81907ddca8"
HAL = "vendor.oculus.hardware.sensors@1.0.so"
MANAGEMENT = {"enterDMM", "exitDMM", "getAdvertisingControllers", "pairController",
              "unpairController", "updateFirmware"}
PICO = {
    "libtrackerclient.pxr.so": {
        "SetDevDiscoverySwitch", "SetTrackerDevDiscoveryCallback", "StartTrackerPairing",
        "GetTrackerStatus", "SetTrackerConnectCallback", "SetTrackerDisconnectCallback",
        "GetTrackerOfflineInfo", "GetTrackerBatteryStatus", "GetTrackerCaliState",
        "GetTrackerCalibration", "GetTrackerInfoForAlg"},
    "libtrackingclient.pxr.so": {
        "setDevDiscoverySwitch", "startTrackerPairing", "GetSwiftConnectState",
        "GetSwiftTrackerBattery", "GetSwiftCalibState", "GetSwiftImuData",
        "SetRawTrackerImuCallback", "GetBodyTrackingData"},
}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def quest_payload(src):
    with ZipFile(src) as archive:
        entry = archive.getinfo("payload.bin")
        require(entry.compress_type == ZIP_STORED, "expected uncompressed A/B payload")
    src.seek(entry.header_offset)
    name, extra = struct.unpack_from("<HH", src.read(30), 26)
    src.seek(name + extra, 1)
    header = struct.unpack(">4sQQI", src.read(24))
    require(header == (b"CrAU", 2, 104380, 267), "unexpected eureka payload header")
    meta = src.read(header[2])
    require(sha(meta) == QUEST_META, "expected Quest 3 52433670017700520 manifest")
    return src.tell() + header[3], {one(p, 1).decode(): p for p in fields(meta, 13)}


def quest_libraries(ota, directory):
    """Ext4 in the Quest OTA. Partition.fill verifies each operation before decoding."""
    result = {}
    with ota.open("rb") as src:
        base, parts = quest_payload(src)
        for part in ("odm", "system_ext"):
            image = directory / (part + ".img")
            table = parts[part]
            info = one(table, 7)
            extent = Partition(src, base, table, image)
            extent.fill(0, one(info, 1))
            digest = hashlib.sha256()
            with image.open("rb") as buf:
                for chunk in iter(lambda: buf.read(1024 * 1024), b""):
                    digest.update(chunk)
            require(digest.digest() == one(info, 2), "image hash mismatch: " + part)
            for path, expected in QUEST_FILES.items():
                if not path.startswith("/" + part + "/"):
                    continue
                name = path.removeprefix("/" + part)
                data = subprocess.check_output(["debugfs", "-R", "cat " + name, image],
                                               stderr=subprocess.PIPE)
                require(sha(data) == expected, "file mismatch: " + path)
                out = directory / (part + "-" + Path(name).name)
                out.write_bytes(data)
                result[out.name] = out
            image.unlink()
    return result


def symbols(path, defined=True):
    return subprocess.check_output(["aarch64-linux-gnu-nm", "-DC",
                                    "--defined-only" if defined else "--undefined-only", path],
                                   text=True)


def hidl_profile(text):
    prefix = r"::BpHwController"
    mgmt = set(re.findall(r"::BnHwControllerManagementClient::_hidl_(\w+)\(", text))
    require(mgmt == MANAGEMENT, "controller management API changed")
    for method, argument in (("ManagementClient::getAdvertisingControllers", "AdvertisingControllerInfo"),
                             ("ManagementClient::pairController", "ControllerAddr"),
                             ("StreamingClient::enable", "ControllerAddr")):
        require(re.search(prefix + method + r"\([^\n]*::" + argument + r"\b", text),
                "unexpected type for " + method)
    streams = dict(re.findall(prefix + r"Provider::prepare(\w+Stream)\(android::hardware::"
                              r"MQDescriptor<vendor::oculus::hardware::sensors::V1_0::(\w+),", text))
    require(len(streams) == 14 and streams.get("ImuStream") == "ControllerImuData"
            and streams.get("StateStream") == "PairedControllerInfo"
            and streams.get("HidInputStream") == "HidInput", "unexpected controller data queues")
    return streams


def check(quest, pico):
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        files = quest_libraries(quest, work)
        require(len(files) == len(QUEST_FILES), "incomplete Quest extraction")
        require(b"Pulsar Host" in files["odm-syncboss-app.bin"].read_bytes(), "unexpected host")
        exports = {name: symbols(path) for name, path in files.items() if path.suffix != ".bin"}
        streams = hidl_profile(exports["odm-" + HAL])
        require(streams == hidl_profile(exports["system_ext-" + HAL]), "HIDL copies disagree")
        wrapper = exports["system_ext-libvrsensors-hidlwrapper.so"]
        for name in ("ControllerManagementClient::pairController", "ControllerStreamingClient::enable"):
            require(name + "(OVR::Sensors::v1::ControllerAddr)" in wrapper, name)
        require("syncboss_input_enumerate_advertising_devices" in symbols(
            files["odm-vendor.oculus.hardware.sensors@1.0-service"], False), "discovery import changed")
        require("syncboss_input_pair" in symbols(files["odm-libsyncbossmanager.so"], False),
                "pairing import changed")
        print("Quest 3: verified", len(files), "files, both HIDL copies and controller address arguments")
        print("Management:", ", ".join(sorted(MANAGEMENT)))
        print("Queue record types:", ", ".join(sorted(streams.values())))
        quest_symbols = {line.split()[2] for text in exports.values() for line in text.splitlines()
                         if len(line.split()) >= 3}
        with pico.open("rb") as src:
            base, parts = payload(src)
            image = Partition(src, base, parts["system_ext"], work / "pico.img")
            for name, expected in PICO.items():
                data = image.read("/lib64/" + name)
                require(sha(data) == SERVICES["/system_ext/lib64/" + name], "mismatch: " + name)
                if name == "libtrackerclient.pxr.so":
                    require(b"PicoStation-new" in data, "unexpected station binding")
                out = work / name
                out.write_bytes(data)
                found = {line.split()[2] for line in symbols(out).splitlines() if len(line.split()) >= 3}
                require(expected <= found, "unexpected PICO interfaces: " + name)
                matches = expected & quest_symbols
                print(f"{name}: {len(expected)} PICO client exports, {len(matches)} exact matches "
                      "in inspected Quest exports")
                require(not matches, "review matching functions before assuming compatibility")
    print("Static API comparison only. No raw-radio compatibility or real pairing demonstrated.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--quest", type=Path, default=ROOT / "q3_52433670017700520 (1).zip")
    parser.add_argument("--pico", type=Path,
                        default=ROOT / "5.15.4-202601232111-RELEASE-user-sparrow-b8046-d7d0a0c4ae.zip")
    args = parser.parse_args()
    if not args.quest.is_file() or not args.pico.is_file():
        parser.error("provide the two local OTA zip files")
    check(args.quest, args.pico)
