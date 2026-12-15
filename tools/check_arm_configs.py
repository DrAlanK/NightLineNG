"""Offline. Run :app:testDebugUnitTest first. Requires QEMU user-mode for both ARM ABIs."""
from pathlib import Path
import subprocess
import os

root = Path(__file__).resolve().parents[1] / "app"
rules = root / "src/main/assets/rules"
fixtures = sorted((root / "build/core-fixtures").glob("*.json"))
if len(fixtures) < 12:
    raise SystemExit("Missing fixtures. Run :app:testDebugUnitTest first.")
failures = 0
for abi, emulator in (("arm64-v8a", "qemu-aarch64"), ("armeabi-v7a", "qemu-arm")):
    for config in fixtures:
        xray = config.name.startswith('XRAY-')
        exe = root / 'src/main/jniLibs' / abi / ('libxray.so' if xray else 'libsingbox.so')
        exe.chmod(exe.stat().st_mode | 0o100)
        args = ['run', '-test', '-c'] if xray else ['check', '-c']
        run = subprocess.run([emulator, str(exe), *args, str(config)],
            env={**os.environ, "XRAY_LOCATION_ASSET": str(rules)}, capture_output=True, text=True,timeout=40)
        print(abi, config.name, run.returncode, flush=True)
        if run.returncode:
            print((run.stdout+run.stderr)[-1200:], flush=True)
            failures += 1
raise SystemExit(bool(failures))
