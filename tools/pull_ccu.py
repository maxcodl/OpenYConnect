#!/usr/bin/env python3
"""Pull raw CCU recordings from a phone running a debug build and decode them.

Usage: python3 tools/pull_ccu.py            pull over USB, then decode
       python3 tools/pull_ccu.py --decode   decode what was already pulled

Writes ccu-data/raw/*.csv (as recorded), ccu-data/fields.csv (every field of every message) and
ccu-data/engine.csv (known values). The data contains the VIN: keep it private.
"""
import csv, io, os, pathlib, shutil, subprocess, sys, tarfile

OUT = pathlib.Path(__file__).resolve().parent.parent / "ccu-data"
START = {0x55, 0x56, 0x59, 0x5A, 0x5B, 0x60, 0x61, 0x62, 0x6A, 0x6B, 0x6C, 0x6E, 0xA6, 0xA9, 0xAA}


def adb():
    home = os.environ.get("ANDROID_HOME", "/opt/homebrew/share/android-commandlinetools")
    return shutil.which("adb") or f"{home}/platform-tools/adb"


def pull():
    r = subprocess.run([adb(), "exec-out", "run-as org.openyconnect tar -cf - -C files raw"], capture_output=True)
    try:
        tar = tarfile.open(fileobj=io.BytesIO(r.stdout))
    except tarfile.TarError:
        sys.exit("Nothing pulled. Is the phone connected, the debug build installed and something recorded?\n"
                 + (r.stderr + r.stdout[:300]).decode(errors="replace"))
    (OUT / "raw").mkdir(parents=True, exist_ok=True)
    n = 0
    for m in tar:
        if m.isfile():
            (OUT / "raw" / pathlib.PurePath(m.name).name).write_bytes(tar.extractfile(m).read())
            n += 1
    print(f"pulled {n} recordings")


def frames(buf):
    """Takes complete frames off the front of buf (same rules as FrameParser.kt)."""
    while buf:
        if buf[0] not in START:
            del buf[0]; continue
        if len(buf) < 2:
            return
        p, fields = 2, []
        for _ in range(buf[1]):
            if p + 3 > len(buf):
                p = None; break
            n = buf[p + 2]
            fields.append((buf[p] << 8 | buf[p + 1], bytes(buf[p + 3:p + 3 + n])))
            p += 3 + n
        if p is None or p + 2 > len(buf):
            if len(buf) > 4096:
                del buf[0]; continue
            return
        if sum(buf[:p + 2]) & 0xFF:
            del buf[0]; continue
        yield buf[0], buf[p], fields
        del buf[:p + 2]


def engine(d):
    """Field 0001, formulas as in Decode.kt."""
    return dict(rpm=d[0] << 8 | d[1], kmh=d[2], ignition_deg=d[4] - 30, volts=round(d[6] * 18.75 / 256, 2),
                throttle_pct=round(d[8] * 125 / 256, 1), coolant_c=d[14] - 30, intake_c=d[15] - 30,
                map_kpa=round(d[16] * 127 / 256, 1), faults=d[23], load_pct=round(d[27] * 100 / 255, 1))


def decode():
    cols = ["session", "ms", "rpm", "kmh", "ignition_deg", "volts", "throttle_pct", "coolant_c", "intake_c", "map_kpa",
            "faults", "load_pct", "odo_km", "fuel_lph"]
    n = bad = 0
    with open(OUT / "fields.csv", "w", newline="") as a, open(OUT / "engine.csv", "w", newline="") as b:
        fw = csv.writer(a); fw.writerow(["session", "ms", "type", "counter", "field", "hex"])
        ew = csv.DictWriter(b, cols); ew.writeheader()
        for f in sorted((OUT / "raw").glob("ccu-*.csv")):
            buf, fuel = bytearray(), ""
            for line in f.read_text().splitlines()[1:]:
                try:
                    ms, h = line.split(","); buf += bytes.fromhex(h)
                except ValueError:
                    bad += 1; continue  # line cut off when the app was killed
                for t, c, fields in frames(buf):
                    n += 1; d = dict(fields)
                    fw.writerows([f.stem, ms, f"{t:02X}", c, f"{i:04X}", v.hex().upper()] for i, v in fields)
                    if len(d.get(0x023E, b"")) >= 2:
                        fuel = round(int.from_bytes(d[0x023E][:2], "big") * 0.036, 3)
                    if len(d.get(0x0001, b"")) >= 33:
                        odo = int.from_bytes(d[0x0048][:4], "big") / 10 if 0x0048 in d else ""
                        ew.writerow(dict(session=f.stem, ms=ms, **engine(d[0x0001]), odo_km=odo, fuel_lph=fuel))
    print(f"decoded {n} messages, {bad} damaged lines -> {OUT}")


if __name__ == "__main__":
    if "--decode" not in sys.argv:
        pull()
    decode()
