"""Fetch only the pinned Android platform jar, D8/R8 and OpenXR loader. JDK/NDK supplied separately."""
import hashlib, os, sys, zipfile
from pathlib import Path
from urllib.request import urlopen

Q = Path(os.environ.get("QTOOLS", "/tmp/qph")).resolve()
Q.mkdir(exist_ok=True,parents=True)
REQUIRED = {
    "platform": ("https://dl.google.com/android/repository/platform-34-ext7_r03.zip",
                 "16fdb74c55e59ae3ef52def135aec713508467bd56d7dabcd8c9be31fa8b20f3"),
    "r8": ("https://dl.google.com/dl/android/maven2/com/android/tools/r8/8.5.35/r8-8.5.35.jar",
           "4733945987ee0a840fafc34080b135259e01678412e07212b23f706334290294"),
    "xr": ("https://repo.maven.apache.org/maven2/org/khronos/openxr/openxr_loader_for_android/1.1.46/openxr_loader_for_android-1.1.46.aar",
           "c2f5268dcdc461dfc5cec16317c4cb317eb22768f5a9ef576d0db17765da0466")
}

def publish(name,data,expected):
    if hashlib.sha256(data).hexdigest()!=expected:
        raise ValueError(f"unexpected SHA-256 for {name}")
    dest=Q/name
    if not dest.exists():
        temp=Q/(name+".part")
        temp.write_bytes(data)
        temp.replace(dest)
    elif dest.read_bytes()!=data:
        raise ValueError(f"choose an empty QTOOLS directory or check {dest}")
    print(f"verified {name}")

if __name__=="__main__":
    for name,(url,digest) in REQUIRED.items():
        path=Q/name
        if path.exists():
            data=path.read_bytes()
        else:
            with urlopen(url,timeout=90) as stream:
                data=stream.read()
        publish(name,data,digest)
    with zipfile.ZipFile(Q/"platform") as z:
        jar,=[n for n in z.namelist() if n.endswith("/android.jar")]
        publish("android.jar",z.read(jar),"6cea1df3efb77103ac3e2beb9bf4718964b0e0869ab16d39d29d5cbae1c147ad")
    sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"connect"))
    from build import classpath
    classpath()
    print("verified dexlib2 dependencies")
