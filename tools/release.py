"""Archive only the port's source and documentation. Never include original APKs or signing files."""
import hashlib
import os
import re
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parent.parent
OUT = Path("dist")
BASE = "QPH-Quest3-0.2.33"
SOURCES = ("connect", "swift", "tools", "native", "tests", "docs", "manifests", "module")
ALLOWED = {".java", ".py", ".cpp", ".c", ".h", ".md", ".xml", ".sh", ".sha256"}
EXTRA = {"module/META-INF/com/google/android/update-binary", "module/META-INF/com/google/android/updater-script",
         "module/module.prop", "native/openxr/LICENSE.txt"}

# The local handoff includes user-supplied ADB endpoints, including in quotes.
# Bare dotted software versions (e.g. the pose engine version) must survive.
ADDRESS = re.compile(
    rb"(?<![\d.])(?:(?:10\.\d{1,3}|192\.168|172\.(?:1[6-9]|2\d|3[01]))"
    rb"\.\d{1,3}\.(?:\d{1,3}|[xX]\b)|(?:\d{1,3}\.){3}\d{1,3}(?=:\d{1,5}\b))(?!\d)"
)

def source_bytes(path):
    raw = path.read_bytes()
    return ADDRESS.sub(b"ADB_HOST", raw) if path.suffix == ".md" else raw

def checksum(path):
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()

def archive():
    os.chdir(ROOT)
    module = OUT / (BASE + "-experimental.zip")
    source = OUT / (BASE + "-source.zip")
    with zipfile.ZipFile(module) as archive:
        prop = Path("module/module.prop").read_bytes()
        if (archive.read("module.prop") != prop or
                "version=" + BASE.removeprefix("QPH-Quest3-") + "-experimental" not in prop.decode().splitlines()):
            raise ValueError("Module and source versions do not match")
    files = [Path(name) for name in ("README.md", "LICENSE", "NOTICE", "AUTHORS", ".gitignore")]
    for directory in SOURCES:
        for p in Path(directory).rglob("*"):
            if p.is_symlink():
                raise ValueError(p)
            if p.is_file() and "__pycache__" not in p.parts:
                if p.suffix not in ALLOWED and p.as_posix() not in EXTRA:
                    raise ValueError("Unexpected file: " + str(p))
                files.append(p)
    with zipfile.ZipFile(source, "w") as out:
        for p in sorted(files):
            item = zipfile.ZipInfo(BASE + "/" + p.as_posix(), (2026, 1, 1, 0, 0, 0))
            item.external_attr = 0o100644 << 16
            out.writestr(item, source_bytes(p), zipfile.ZIP_DEFLATED, compresslevel=9)
    sums = ""
    for path in (module, source):
        with zipfile.ZipFile(path) as package:
            if package.testzip() or len(package.infolist()) != len(set(package.namelist())):
                raise ValueError(path)
        sums += checksum(path) + "  " + path.name + "\n"
    (OUT / "SHA256SUMS").write_text(sums)
    (OUT / ("SHA256SUMS-" + BASE.removeprefix("QPH-Quest3-"))).write_text(sums)
    print(sums, end="")

if __name__ == "__main__":
    archive()
