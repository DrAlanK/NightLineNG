"""Fail if an APK is missing a core, notice, data, or has a wrong ELF target."""
import struct
import sys
from pathlib import Path
from zipfile import ZipFile

abi_targets = {'armeabi-v7a': (1, 40), 'arm64-v8a': (2, 183)}
libraries = {'lib' + x + '.so' for x in (
    'xray', 'singbox','usque','hev-socks5-tunnel','nightline-awg','tor','aether',
    'nightline-tun2socks','gojni','c++_shared','alan_rip_dpi','nightline_oob')}
assets = [
    'nightline/worker-single-file.js', 'geoip/country.bin',
    'licenses/db-ip-lite-CC-BY-4.0.txt', 'licenses/NightLineNG-GPL-3.0.txt',
    'licenses/THIRD_PARTY_NOTICES.md', 'licenses/psiphon-tunnel-core-LICENSE.txt',
    'licenses/flag-icons-MIT.txt', 'licenses/ndk-NOTICE.txt',
    'rules/geoip.dat','rules/geosite.dat','rules/geoip-ir.srs','rules/geosite-ir.srs'
]

def require(ok, message):
    if not ok:
        raise ValueError(message)

def verify(path):
    apk = Path(path)
    with ZipFile(apk) as z:
        require(z.testzip() is None, 'APK CRC failure')
        names = z.namelist()
        require(len(set(names)) == len(names), 'Duplicate APK entries')
        libs = [n for n in names if n.startswith('lib/') and n.endswith('.so')]
        abis = {p.split('/')[1] for p in libs}
        require(len(abis) == 1, f'Not a split: {abis}')
        abi = abis.pop()
        require(abi in abi_targets and abi in apk.name, f'Incorrect target: {abi}')
        require(libraries <= {Path(f).name for f in libs}, 'Missing core')
        for name in libs:
            with z.open(name) as f:
                data = f.read(8192)
            require(data[:4] == b'\x7fELF' and data[5] == 1, name)
            require((data[4], struct.unpack_from('<H',data,18)[0]) == abi_targets[abi], name)
            if abi == 'arm64-v8a':
                offset = struct.unpack_from('<Q', data, 32)[0]
                size, count = struct.unpack_from('<HH', data, 54)
                for i in range(count):
                    start = offset + i * size
                    if struct.unpack_from('<I',data,start)[0] == 1:
                        file_offset, addr = struct.unpack_from('<QQ',data,start+8)
                        align = struct.unpack_from('<Q',data,start+48)[0]
                        require(align >= 16384 and (file_offset - addr) % 16384 == 0,
                                f'ARM64 LOAD segment is not aligned for 16 KiB pages in {name}')
        for name in [f'assets/{a}' for a in assets] + ['AndroidManifest.xml', 'classes.dex']:
            require(z.getinfo(name).file_size > 0, name)
        # R8 may shorten resource paths. Check by extension instead of base name.
        require(sum(n.endswith('.ttf') for n in names) >= 8, 'Missing fonts')
        require(sum(n.endswith('.webp') for n in names) == 257, 'Missing flags')
        print(f'{apk.name} / {abi} / {len(libs)} ELF files / {apk.stat().st_size} bytes / verified')

if __name__ == '__main__':
    if len(sys.argv) < 2:
        raise SystemExit('Pass one or more APK paths')
    for filename in sys.argv[1:]:
        verify(filename)
