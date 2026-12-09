"""Run all host Java regression tests using the Android platform API and test-only JSON."""
import os
from pathlib import Path
import subprocess
import tempfile


def main():
    work = Path(__file__).resolve().parent
    sdk = next((work / "toolchain" / "platforms-android-34").rglob("android.jar"))
    json = work / "test-libs" / "json-20240303.jar"
    if not json.is_file():
        raise SystemExit("Missing test-only JSON JAR. See README.md.")
    tests = sorted(work.glob("*Test.java"))
    src = work / "android-src" / "java"
    with tempfile.TemporaryDirectory(prefix="shunshi-java-") as tmp:
        cp = os.pathsep.join(map(str, (tmp, json, sdk)))
        subprocess.run(["javac", "-encoding", "UTF-8", "--release", "8", "-cp", cp,
                        "-sourcepath", src, "-d", tmp, *tests], check=True)
        for test in tests:
            name = ("cn.shunshi.personal." if "package cn.shunshi.personal;" in test.read_text(encoding="utf-8") else "") + test.stem
            subprocess.run(["java", "-cp", cp, name, work / "android-src" / "assets" / "index.html"], check=True)


if __name__ == "__main__":
    main()
