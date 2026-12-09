from pathlib import Path
import argparse
import hashlib
import json
import os
import secrets
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parent.parent
WORK = ROOT / 'work'
SRC = WORK / 'android-src'
ASSETS = SRC / 'assets'
SEED_ASSET = 'seed_state.json'
JAR = WORK / 'toolchain' / 'platforms-android-34' / 'android-34-ext12' / 'android.jar'


def find_build_tools():
    # Build Tools 34.0.0 ships d8 8.2, which crashes on class files produced by JDK 21.
    # Prefer a newer locally installed Build Tools (workspace toolchain is the fallback).
    override = os.environ.get('SHUNSHI_BUILD_TOOLS')
    if override:
        return Path(override)
    roots = [Path(os.environ[key]) for key in ('ANDROID_HOME', 'ANDROID_SDK_ROOT') if os.environ.get(key)]
    if os.environ.get('LOCALAPPDATA'):
        roots.append(Path(os.environ['LOCALAPPDATA']) / 'Android' / 'Sdk')
    for root in roots:
        if not (root / 'build-tools').is_dir():
            continue
        candidates = [item for item in (root / 'build-tools').iterdir() if (item / 'aapt2.exe').is_file()]
        if candidates:
            return max(candidates, key=lambda item: [int(part) if part.isdigit() else 0 for part in item.name.split('.')])
    return WORK / 'toolchain' / 'build-tools-34.0.0' / 'android-14'


TOOLS = find_build_tools()


def run(arguments, env=None):
    print('Running ' + Path(str(arguments[0])).name, flush=True)
    subprocess.run([str(x) for x in arguments], check=True, env=env)


def load_seed(path):
    try:
        # UTF-8 uses at most four bytes per character. Check size before reading it.
        if path.stat().st_size > 12_000_003:
            raise ValueError()
        data = path.read_bytes()
        raw = data.decode('utf-8-sig')
        if len(raw.encode('utf-16-le')) // 2 > 3_000_000 or not isinstance(json.loads(raw), dict):
            raise ValueError()
        return data
    except (OSError, ValueError, RecursionError):
        raise ValueError('Seed must be a readable UTF-8 JSON state object within the app size limit.') from None


def build(directory, asset_dir, java):
    generated = directory / 'generated'
    generated.mkdir()
    compiled = directory / 'compiled.zip'
    run([TOOLS / 'aapt2.exe', 'compile', '--dir', SRC / 'res', '-o', compiled])
    resources = directory / 'resources.apk'
    run([TOOLS / 'aapt2.exe', 'link', '-o', resources, '-I', JAR, '--manifest', SRC / 'AndroidManifest.xml',
         '--java', generated, '-A', asset_dir, compiled])
    classes = directory / 'classes'
    classes.mkdir()
    sources = list((SRC / 'java').rglob('*.java')) + list(generated.rglob('*.java'))
    run([java.with_name('javac.exe'), '-encoding', 'UTF-8', '--release', '8', '-classpath', JAR, '-d', classes, *sources])
    classes_jar = directory / 'classes.jar'
    with zipfile.ZipFile(classes_jar, 'w', zipfile.ZIP_DEFLATED) as archive:
        for item in classes.rglob('*.class'):
            archive.write(item, item.relative_to(classes).as_posix())
    dex = directory / 'dex'
    dex.mkdir()
    run([java, '-cp', TOOLS / 'lib' / 'd8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '26',
         '--lib', JAR, '--output', dex, classes_jar])
    unsigned = directory / 'unsigned.apk'
    with zipfile.ZipFile(resources) as original, zipfile.ZipFile(unsigned, 'w') as result:
        for item in original.infolist():
            result.writestr(item, original.read(item.filename))
        result.write(dex / 'classes.dex', 'classes.dex', compress_type=zipfile.ZIP_DEFLATED)
    aligned = directory / 'aligned.apk'
    run([TOOLS / 'zipalign.exe', '-f', '4', unsigned, aligned])
    return aligned


def sign(aligned, signed, java):
    signing = WORK / 'signing'
    signing.mkdir(exist_ok=True)
    credentials = signing / 'credentials.json'
    if not credentials.exists():
        credentials.write_text(json.dumps({'password': secrets.token_urlsafe(32)}), encoding='utf-8')
    sign_env = os.environ.copy()
    sign_env['SHUNSHI_STORE_PASSWORD'] = json.loads(credentials.read_text(encoding='utf-8'))['password']
    keystore = signing / 'shunshi-personal.p12'
    if not keystore.exists():
        run([java.with_name('keytool.exe'), '-genkeypair', '-keystore', keystore, '-storetype', 'PKCS12',
             '-storepass:env', 'SHUNSHI_STORE_PASSWORD', '-keypass:env', 'SHUNSHI_STORE_PASSWORD',
             '-alias', 'shunshi', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
             '-dname', 'CN=Shunshi Personal'], sign_env)
    signer = TOOLS / 'lib' / 'apksigner.jar'
    run([java, '-jar', signer, 'sign', '--ks', keystore, '--ks-key-alias', 'shunshi',
         '--ks-pass', 'env:SHUNSHI_STORE_PASSWORD', '--key-pass', 'env:SHUNSHI_STORE_PASSWORD',
         '--v4-signing-enabled', 'false', '--out', signed, aligned], sign_env)
    run([java, '-jar', signer, 'verify', '--verbose', signed])
    run([TOOLS / 'zipalign.exe', '-c', '4', signed])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--seed', type=Path, help='Optional UTF-8 state backup to bundle on first install.')
    parser.add_argument('--out', type=Path, help='Destination APK. A seeded build defaults to the -personal filename.')
    args = parser.parse_args()
    version = ET.parse(SRC / 'AndroidManifest.xml').getroot().get('{http://schemas.android.com/apk/res/android}versionName')
    variant = '-personal' if args.seed else ''
    apk = (args.out or ROOT / 'outputs' / ('shunshi-' + version + variant + '.apk')).resolve()
    checksum = apk.with_name(apk.name + '.sha256.txt')
    reserved = ASSETS / SEED_ASSET
    if reserved.exists() or reserved.is_symlink():
        parser.error('Remove the reserved seed_state.json from source assets and pass its separate path via --seed.')
    if apk.suffix.lower() != '.apk' or apk.is_relative_to(SRC.resolve()) or checksum.resolve().is_relative_to(SRC.resolve()):
        parser.error('--out must be an APK path outside the Android source directory.')
    seed = None
    if args.seed:
        seed_path = args.seed.resolve()
        if seed_path.is_relative_to(SRC.resolve()) or seed_path in (apk, checksum.resolve()):
            parser.error('--seed must be outside Android sources and distinct from the build outputs.')
        try:
            seed = load_seed(seed_path)
        except ValueError as error:
            parser.error(str(error))
    java_path = shutil.which('java')
    if not java_path:
        parser.error('Java is required to build the APK.')
    java = Path(java_path).resolve()
    run([sys.executable, WORK / 'prepare_android_ui.py'])
    apk.parent.mkdir(parents=True, exist_ok=True)
    # Every intermediate APK containing the seed is kept in the same disposable directory.
    # tempfile.TemporaryDirectory() creates mode-0700 directories that some Windows sandboxes
    # refuse to write into or delete, so use an ordinary directory and clean it up explicitly.
    temp = apk.parent / ('.shunshi-build-' + secrets.token_hex(4))
    temp.mkdir()
    try:
        directory = temp
        asset_dir = ASSETS
        if seed is not None:
            asset_dir = directory / 'assets'
            shutil.copytree(ASSETS, asset_dir)
            (asset_dir / SEED_ASSET).write_bytes(seed)
        signed = directory / 'signed.apk'
        sign(build(directory, asset_dir, java), signed, java)
        with zipfile.ZipFile(signed) as archive:
            seed_file = 'assets/' + SEED_ASSET
            if seed is None:
                if seed_file in archive.namelist():
                    raise RuntimeError('Unexpected seed in the generic APK.')
            elif archive.read(seed_file) != seed:
                raise RuntimeError('Personal APK seed does not match the requested backup.')
        digest = hashlib.sha256(signed.read_bytes()).hexdigest()
        digest_file = directory / 'sha256.txt'
        digest_file.write_text(digest + '  ' + apk.name + '\n', encoding='utf-8')
        signed.replace(apk)
        digest_file.replace(checksum)
    finally:
        shutil.rmtree(temp, ignore_errors=True)
    print('Built ' + str(apk) + ' (' + str(apk.stat().st_size) + ' bytes)', flush=True)
    print('SHA256 ' + digest, flush=True)


if __name__ == '__main__':
    main()
