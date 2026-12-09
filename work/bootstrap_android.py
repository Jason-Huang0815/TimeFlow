from pathlib import Path
import urllib.request, xml.etree.ElementTree as ET
import hashlib, zipfile, shutil, json, time

BASE = Path(__file__).resolve().parent / 'toolchain'
BASE.mkdir(exist_ok=True)
REPO = 'https://dl.google.com/android/repository/'
metadata = BASE / 'repository.xml'

def download(url, target, expected=None):
    if target.exists() and (expected is None or hashlib.sha1(target.read_bytes()).hexdigest() == expected):
        return
    for attempt in range(3):
        try:
            print('Downloading ' + url, flush=True)
            with urllib.request.urlopen(url, timeout=40) as response, target.open('wb') as output:
                shutil.copyfileobj(response, output, length=1024*1024)
            if expected and hashlib.sha1(target.read_bytes()).hexdigest() != expected:
                raise RuntimeError('Official package checksum mismatch')
            return
        except Exception:
            if attempt == 2: raise
            time.sleep(2)

download(REPO+'repository2-1.xml', metadata)
root = ET.parse(metadata).getroot()
packages = root.findall('remotePackage')
selected=[]
for wanted in ['platforms;android-34', 'build-tools;34.0.0']:
    package = next((p for p in packages if p.get('path') == wanted), None)
    if package is None: raise RuntimeError('Package not found: '+wanted)
    archives=package.find('archives').findall('archive')
    archive=next(a for a in archives if a.findtext('host-os') in (None,'windows'))
    complete=archive.find('complete')
    entry={'package':wanted,'url':REPO+complete.findtext('url'),'sha1':complete.findtext('checksum'),'bytes':int(complete.findtext('size'))}
    selected.append(entry)
    print(json.dumps(entry),flush=True)
    license_id=package.find('uses-license').get('ref')
    license_element=next(x for x in root.findall('license') if x.get('id')==license_id)
    (BASE/'ANDROID-SDK-LICENSE.txt').write_text(license_element.text,encoding='utf-8')
    archive_file=BASE/complete.findtext('url')
    download(entry['url'],archive_file,entry['sha1'])
    destination=BASE/wanted.replace(';','-')
    destination.mkdir(exist_ok=True)
    with zipfile.ZipFile(archive_file) as z:
        for member in z.infolist():
            resolved=(destination/member.filename).resolve()
            if not resolved.is_relative_to(destination.resolve()): raise RuntimeError('Unexpected archive path')
        z.extractall(destination)
(BASE/'packages.json').write_text(json.dumps(selected,indent=2),encoding='utf-8')
print('Official Android build tools ready in workspace.',flush=True)
