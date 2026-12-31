#!/usr/bin/env python3
"""Build only the two DEX files for PICO Connect 10.6.6. Requires JDK 17, D8 and API 34."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
from urllib.request import urlopen
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
TOOLS = Path(os.environ.get("QTOOLS", "/tmp/qph"))
ANDROID = Path(os.environ.get("ANDROID_JAR", TOOLS / "android.jar"))
R8 = Path(os.environ.get("R8_JAR", TOOLS / "r8"))
JDK = Path(os.environ.get("JAVA_HOME", TOOLS / "java")) / "bin"
ORIGINAL = "29caf2b3c4130cf226976a2a5b421bfa783cb5d06b6954d9560b1c908736842c"
MAVEN = "https://repo.maven.apache.org/maven2/"
DEPENDENCIES = {
    "org/smali/dexlib2/2.5.2/dexlib2-2.5.2.jar":
        "5a5c8982d8bd7d6e3bb1a0713049e3c78b719ec32b20f6b619885cec30a0dd61",
    "com/google/guava/guava/27.1-android/guava-27.1-android.jar":
        "686404f2d1d4d221911f96bd627ff60dac2226a5dfa6fb8ba517073eb97ec0ef",
    "com/google/code/findbugs/jsr305/3.0.2/jsr305-3.0.2.jar":
        "766ad2a0783f2687962c8ad74ceecc38a28b9f72a2d085ee438b7813e928d0c7",
    "com/google/guava/failureaccess/1.0.1/failureaccess-1.0.1.jar":
        "a171ee4c734dd2da837e4b16be9df4661afab72a41adaf31eb84dfdaf936ca26",
}


def classpath():
    cache = TOOLS / "dexlib"
    cache.mkdir(parents=True, exist_ok=True)
    paths = []
    for name, expected in DEPENDENCIES.items():
        jar = cache / Path(name).name
        if jar.exists():
            content = jar.read_bytes()
        else:
            with urlopen(MAVEN + name, timeout=45) as stream:
                content = stream.read()
        if hashlib.sha256(content).hexdigest() != expected:
            raise ValueError(f"Unexpected digest for {jar}")
        if not jar.exists():
            jar.write_bytes(content)
        paths.append(str(jar.resolve()))
    return os.pathsep.join(paths)


def build(apk, output):
    with ZipFile(apk) as z:
        data = z.read("classes.dex")
        if "classes2.dex" in z.namelist() or hashlib.sha256(data).hexdigest() != ORIGINAL:
            raise ValueError("Expected the supplied original PICO Connect 10.6.6 classes.dex")
    if not (R8.is_file() and ANDROID.is_file()):
        raise FileNotFoundError("Set R8_JAR and ANDROID_JAR to the D8/R8 and API 34 platform jars")
    java, javac = ((JDK / tool if (JDK / tool).exists() else tool) for tool in ("java", "javac"))
    cp = classpath()
    with TemporaryDirectory() as path:
        temp = Path(path)
        (temp / "d8").mkdir()
        (temp / "original.dex").write_bytes(data)
        subprocess.run([javac, "-encoding", "UTF-8", "-cp", cp, "-d", temp,
                        HERE / "PatchConnect.java"], check=True)
        subprocess.run([javac, "-encoding", "UTF-8", "--release", "8", "-cp", ANDROID,
                        "-d", temp, HERE / "QuestCompat.java", HERE / "DkSession.java",
                        HERE / "BodyState.java", HERE / "PromptWindow.java"], check=True)
        subprocess.run([java, "-Xmx512m", "-cp", R8, "com.android.tools.r8.D8", "--release",
                        "--min-api", "29", "--lib", ANDROID, "--output", temp / "d8",
                        *sorted((temp / "dev/qph/connect").glob("*.class"))], check=True)
        subprocess.run([java, "-Xmx768m", "-cp", cp + os.pathsep + path, "PatchConnect",
                        temp / "original.dex", temp / "classes.dex", temp / "d8/classes.dex"], check=True)
        output.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(temp / "classes.dex", output / "classes.dex")
        shutil.copyfile(temp / "d8/classes.dex", output / "classes2.dex")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    build(args.apk, args.output)
