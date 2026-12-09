from pathlib import Path

assets = Path(__file__).resolve().parent / 'android-src' / 'assets'
if not (assets / 'index.html').is_file():
    raise FileNotFoundError('Missing bundled v2 UI: work/android-src/assets/index.html')
(assets / 'img').mkdir(exist_ok=True)
print('Using the bundled Android UI and local illustration directory.')
