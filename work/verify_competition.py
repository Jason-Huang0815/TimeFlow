"""Verify the submission inputs, CSV and release APK; optionally assemble the source ZIP."""
import argparse
import csv
import hashlib
import io
import re
import struct
import subprocess
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile
from xml.etree import ElementTree

from build_android import ordinary_temp_directory

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / "work"
SRC = WORK / "android-src"
APK = ROOT / "outputs/shunshi-4.0.1.apk"
CHECKSUM = APK.with_name(APK.name + ".sha256.txt")
SCRIPTS = ["bootstrap_android.py", "build_android.py", "prepare_android_ui.py", "verify_java.py", "verify_competition.py", "make-widget-preview.ps1"]
KNOWN_MARKERS = {
    2: "f5648daa9b7d3583bc55985e1ad046bfd5d77b3e7d1ff58337fb5f2e6a6c38da",
    4: "10cd09fd5d3ced79632223be674a7bd8e0a488140a132c4d4c77384da7204c0d",
}


def inputs():
    files = [SRC / "AndroidManifest.xml", SRC / "assets/index.html", ROOT / "README.md", ROOT / ".gitignore", APK, CHECKSUM]
    files.extend((SRC / "java").rglob("*.java"))
    files.extend((SRC / "res").rglob("*.xml"))
    files.extend(SRC / "res/drawable-nodpi" / name for name in ("ic_app_launcher.png", "widget_preview.png"))
    files.extend(WORK / name for name in SCRIPTS)
    files.extend(WORK.glob("*Test.java"))
    files.extend(WORK.glob("verify-*.cjs"))
    if set(SRC.rglob("*")) - set(files) - {p for p in SRC.rglob("*") if p.is_dir()}:
        raise ValueError("Unexpected file in production source tree")
    return sorted(files)


def verify_anonymous(files):
    identifier = re.compile(r"[\u3400-\u9fff]{2,}(?:大[学]|学[院]|中[学])|(?:姓[名]|学[号]|指导教[师]|班[级])\s*[:：]\s*[\w\u3400-\u9fff]+|[\w.-]+@(?:[\w-]+\.)+edu\.cn", re.I)
    seen = set()
    for path in files:
        if path.suffix in {".apk", ".png"}:
            continue
        body = path.read_text(encoding="utf-8")
        if identifier.search(body):
            raise ValueError("Review identifying label in " + path.name)
        for run in re.findall(r"[\u3400-\u9fff]+", body):
            for size, digest in KNOWN_MARKERS.items():
                for i in range(len(run) - size + 1):
                    word = run[i:i + size]
                    if word not in seen and hashlib.sha256(word.encode()).hexdigest() == digest:
                        raise ValueError("Identifying keyword in " + path.name)
                    seen.add(word)


def verify_csv():
    js = r"""
const fs=require('node:fs'), vm=require('node:vm');
const html=fs.readFileSync(process.argv[1],'utf8');
const source=html.slice(html.indexOf('function experimentCsv('),html.indexOf('function switchCompetitionDemo('));
const fixture={benchmark_logs:[{id:'a,"b"',action:'=text,\n"测"',at:123,local_ms:0,ai_tokens:null,accepted:false}],
  ml_state:{sample_count:25,mean_error:-0.25,review_weights:[1,2]},monthly_stats:[{month:'2026-11',flex:3}]};
process.stdout.write(vm.runInNewContext(source+';experimentCsv(state,false)', {state:fixture}));
"""
    raw = subprocess.check_output(["node", "-e", js, SRC / "assets/index.html"])
    assert raw.startswith(b"\xef\xbb\xbf") and raw.endswith(b"\r\n")
    rows = list(csv.DictReader(io.StringIO(raw.decode("utf-8-sig"), newline=""), strict=True))
    assert all(None not in row and None not in row.values() and row["dataset"] == "local" for row in rows)
    bench, *_, month = rows
    assert (bench["id"], bench["action"], bench["local_ms"], bench["ai_tokens"], bench["accepted"]) == ('a,"b"', '\'=text,\n"测"', "0", "", "false")
    assert any(r["section"] == "ml_state" and r["metric"] == "mean_error" and r["value"] == "-0.25" for r in rows)
    assert month["section"] == "monthly_stats" and month["actual_min"] == "0" and month["flex"] == "3"


def verify_apk():
    manifest = ElementTree.parse(SRC / "AndroidManifest.xml").getroot()
    ns = "{http://schemas.android.com/apk/res/android}"
    assert (manifest.get(ns + "versionName"), manifest.get(ns + "versionCode")) == ("4.0.1", "74")
    assert manifest.get("package") == "cn.shunshi.personal"
    widget = ElementTree.parse(SRC / "res/xml/next_widget.xml").getroot()
    assert widget.get(ns + "previewImage") == "@drawable/widget_preview"
    assert widget.get(ns + "previewLayout") == "@layout/next_widget"
    assert widget.get(ns + "description") == "@string/widget_description"
    strings = ElementTree.parse(SRC / "res/values/strings.xml").getroot()
    assert strings.find("./string[@name='widget_description']").text.strip()
    preview = (SRC / "res/drawable-nodpi/widget_preview.png").read_bytes()
    assert preview.startswith(b"\x89PNG\r\n\x1a\n") and struct.unpack_from(">II", preview, 16) == (720, 360)
    offset = 8
    while offset < len(preview):
        size, kind = struct.unpack_from(">I4s", preview, offset)
        assert kind in {b"IHDR", b"sRGB", b"gAMA", b"pHYs", b"IDAT", b"IEND"}, "Unexpected PNG metadata"
        offset += size + 12
    assert offset == len(preview)
    assert CHECKSUM.read_text(encoding="utf-8").split() == [hashlib.sha256(APK.read_bytes()).hexdigest(), APK.name]
    with ZipFile(APK) as bundle:
        names = bundle.namelist()
        assert [n for n in names if n.startswith("assets/")] == ["assets/index.html"]
        assert sum(Path(n).name == "widget_preview.png" for n in names) == 1
        assert bundle.read("assets/index.html") == (SRC / "assets/index.html").read_bytes()
        assert [n for n in names if n.endswith(".dex")] == ["classes.dex"]
        assert not any(n.endswith((".jar", ".so")) for n in names)
        # Defined classes, as opposed to referenced platform API types.
        dex = bundle.read("classes.dex")
        strings = struct.unpack_from("<I", dex, 60)[0]
        types = struct.unpack_from("<I", dex, 68)[0]
        count, classes = struct.unpack_from("<II", dex, 96)
        for i in range(count):
            idx = struct.unpack_from("<I", dex, classes + i * 32)[0]
            name_idx = struct.unpack_from("<I", dex, types + idx * 4)[0]
            offset = struct.unpack_from("<I", dex, strings + name_idx * 4)[0]
            while dex[offset] & 128:
                offset += 1
            assert dex.startswith(b"Lcn/shunshi/personal/", offset + 1), "External class in release DEX"
    assert len(list((SRC / "java").rglob("*.java"))) == 33


def package(files, dest):
    dest.parent.mkdir(parents=True, exist_ok=True)
    with ordinary_temp_directory(dest.parent, ".shunshi-package-") as tmp:
        staged = tmp / dest.name
        expected = {p.relative_to(ROOT).as_posix(): p for p in files}
        with ZipFile(staged, "w", ZIP_DEFLATED) as archive:
            archive.writestr("work/android-src/assets/img/", "")
            for name, path in expected.items():
                archive.write(path, name)
        with ZipFile(staged) as archive:
            assert set(archive.namelist()) == set(expected) | {"work/android-src/assets/img/"}
            for name, path in expected.items():
                assert archive.read(name) == path.read_bytes()
        staged.replace(dest)
    print("PASS submission ZIP entries and byte-for-byte contents")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--package", action="store_true")
    parser.add_argument("--archive", type=Path, default=APK.parent / "四驱战车-作品应用程序源代码-v4.0.1.zip")
    args = parser.parse_args()
    files = inputs()
    verify_anonymous(files)
    verify_csv()
    verify_apk()
    print("PASS submission anonymity scan, CSV round trip and first-party-only DEX")
    if args.package:
        package(files, args.archive)
