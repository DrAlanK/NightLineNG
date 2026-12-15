"""Prepare pinned Android inputs. --psiphon-only complements the source-build CI."""
import argparse
import hashlib
from pathlib import Path
import shutil
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / 'app/src/main'
LICENSES = MAIN / 'assets/licenses'
BASE = 'https://github.com/youdidking/NightLineNG/releases/download/v1.0.0/'
PSI = 'https://github.com/Psiphon-Labs/psiphon-tunnel-core/releases/download/v2.0.44/'
PREVIOUS = {
    'arm64-v8a': 'ae0670feda2b7415fbf6e209bcfdc89f9a8467b779b5e747418b3c663857943e',
    'armeabi-v7a': '08a85cecdd273f3aa7b9bedb3d9858f1fbbfddb5e540195dcdc8be7b86294a18'
}

def verified(url, expected, cache):
    path = cache / url.split('/')[-1]
    if not path.exists():
        partial = path.with_suffix('.partial')
        subprocess.run(['curl','-fLsS','--retry','3','--proto','=https',url,'-o',str(partial)],check=True)
        partial.replace(path)
    if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        raise ValueError('SHA-256 mismatch for ' + path.name)
    return path

def extract(archive, member, output):
    output.parent.mkdir(exist_ok=True, parents=True)
    with archive.open(member) as src, output.open('wb') as dst:
        shutil.copyfileobj(src, dst)

def arm64_runtime(cache):
    """Read just two members of Google's 722 MB archive and pin their contents.
    The C++ runtime from the Aether build used 4 KiB ARM64 page alignment.
    A sparse local copy lets ZipFile handle compression and check the CRC.
    """
    url = 'https://dl.google.com/android/repository/android-ndk-r28c-linux.zip'
    def part(start, end):
        data = subprocess.check_output(['curl', '-fsSL', '--retry', '3', '--range',
            f'{start}-{end}', '--max-filesize', str(end-start+1), url])
        if len(data) != end - start + 1:
            raise ValueError('Invalid NDK range response')
        return data
    files = {
        'android-ndk-r28c/NOTICE': ('faf0dc52cf6ce9ab09a04b0c074a378dd2565ee1ed9bc1179d83793bcdba012e',
            LICENSES / 'ndk-NOTICE.txt'),
        'android-ndk-r28c/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so':
            ('ab4e6c71b96b851de45a8a9bd86369e7dbc2130a44b3b4520564be94847910f2',
             MAIN / 'jniLibs/arm64-v8a/libc++_shared.so')
    }
    with tempfile.TemporaryFile(dir=cache) as f:
        f.seek(720720887)
        f.write(part(720720887, 722261333))
        with ZipFile(f) as archive:
            for name, (digest, dest) in files.items():
                member = archive.getinfo(name)
                if member.file_size > 10000000 or member.compress_size > 3000000:
                    raise ValueError('Unexpected NDK member length')
                f.seek(member.header_offset)
                f.write(part(member.header_offset, member.header_offset + member.compress_size + 1024))
                f.flush()
                blob = archive.read(member)
                if hashlib.sha256(blob).hexdigest() != digest:
                    raise ValueError('SHA-256 mismatch for ' + name)
                dest.parent.mkdir(parents=True,exist_ok=True)
                dest.write_bytes(blob)
                if dest.suffix == '.so' and shutil.which('llvm-strip'):
                    subprocess.run(['llvm-strip','--strip-unneeded',str(dest)],check=True)


def prepare(cache, only):
    LICENSES.mkdir(exist_ok=True, parents=True)
    zip_path = verified(PSI+'Psiphon-Android-Library.zip',
        'f79bc5667f5469dc8de62e995c0e1df010a8e4b5f6273798ec048ecc7759b70c',cache)
    with ZipFile(zip_path) as z:
        extract(z,'Psiphon-Android-Library/ca.psiphon.aar',ROOT/'engines/manager/libs/ca.psiphon.aar')
    license_path = verified('https://raw.githubusercontent.com/Psiphon-Labs/psiphon-tunnel-core/v2.0.44/LICENSE',
        '0ae0485a5bd37a63e63603596417e4eb0e653334fa6c7f932ca3a0e85d4af227',cache)
    shutil.copyfile(license_path,LICENSES/'psiphon-tunnel-core-LICENSE.txt')
    if only:
        return
    # Import native libraries and data only. All Kotlin, Java, manifests, XML
    # and DEX are rebuilt by Gradle from the current project.
    for abi, sha in PREVIOUS.items():
        with ZipFile(verified(BASE+f'NightLineNG-v1.0.0-{abi}.apk',sha,cache)) as z:
            for name in z.namelist():
                if '..' in Path(name).parts or name.endswith('/'):
                    continue
                if name.startswith('lib/'+abi+'/') and not name.endswith('libandroidx.graphics.path.so'):
                    extract(z,name,MAIN/'jniLibs'/abi/Path(name).name)
                if abi == 'arm64-v8a':
                    if name.startswith('assets/'):
                        extract(z,name,MAIN/name)
                    elif name.startswith('res/font/') and name.endswith('.ttf'):
                        extract(z,name,ROOT/'core/design/src/main'/name)
    shutil.copyfile(ROOT/'THIRD_PARTY_NOTICES.md',LICENSES/'THIRD_PARTY_NOTICES.md')
    shutil.copyfile(ROOT/'LICENSE',LICENSES/'NightLineNG-GPL-3.0.txt')

if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--psiphon-only',action='store_true')
    parser.add_argument('--cache',type=Path)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as tmp:
        cache = args.cache or Path(tmp)
        cache.mkdir(parents=True,exist_ok=True)
        prepare(cache, args.psiphon_only)
        arm64_runtime(cache)
        shutil.copyfile(ROOT/'docs/flag-icons-MIT.txt',LICENSES/'flag-icons-MIT.txt')
