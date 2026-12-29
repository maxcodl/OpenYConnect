#!/usr/bin/env python3
"""Pull raw CCU recordings from a phone running a debug build and decode them.

Usage: python3 tools/pull_ccu.py            pull over USB, then decode
       python3 tools/pull_ccu.py --decode   decode what was already pulled

Writes ccu-data/raw.db (SQLite, packets as recorded; pulls add up, also after deleting on the phone),
ccu-data/fields.csv (every field of every message) and ccu-data/engine.csv (known values). The phone's motion sensor goes
to ccu-data/motion.db, packed as described in MotionBlock.kt and MotionLog.kt. The data contains the VIN: keep it private.
"""
import contextlib, csv, io, os, pathlib, shutil, sqlite3, subprocess, sys, tarfile, tempfile

OUT = pathlib.Path(__file__).resolve().parent.parent / "ccu-data"
START = {0x55, 0x56, 0x59, 0x5A, 0x5B, 0x60, 0x61, 0x62, 0x6A, 0x6B, 0x6C, 0x6E, 0xA6, 0xA9, 0xAA}


def adb():
    home = os.environ.get("ANDROID_HOME", "/opt/homebrew/share/android-commandlinetools")
    return shutil.which("adb") or f"{home}/platform-tools/adb"


def pull():
    r = subprocess.run([adb(), "exec-out", "run-as org.openyconnect sh -c 'cd databases && tar -cf - raw.db* $(ls motion.db* 2>/dev/null)'"], capture_output=True)
    with tempfile.TemporaryDirectory() as d:
        try:
            with tarfile.open(fileobj=io.BytesIO(r.stdout)) as tar:
                for m in tar:
                    if m.isfile() and m.name in ("raw.db", "raw.db-wal", "motion.db", "motion.db-wal"):  # the WAL holds the newest packets
                        (pathlib.Path(d) / m.name).write_bytes(tar.extractfile(m).read())
        except tarfile.TarError:
            pass
        if not (pathlib.Path(d) / "raw.db").exists():
            sys.exit("Nothing pulled. Is the phone connected, the debug build installed and something recorded?\n"
                     + (r.stderr + r.stdout[:300]).decode(errors="replace"))
        merge(pathlib.Path(d) / "raw.db")
        if (pathlib.Path(d) / "motion.db").exists():
            merge(pathlib.Path(d) / "motion.db")


def merge(new):
    """Adds the pulled sessions; one pulled before is replaced, since it may have grown."""
    OUT.mkdir(exist_ok=True)
    with contextlib.closing(sqlite3.connect(OUT / new.name)) as db:
        db.execute("CREATE TABLE IF NOT EXISTS sessions (id INTEGER PRIMARY KEY)")
        db.execute("CREATE TABLE IF NOT EXISTS packets (session INTEGER NOT NULL, ms INTEGER NOT NULL, data BLOB NOT NULL)")
        db.commit()
        db.execute("ATTACH ? AS new", (str(new),))
        if db.execute("PRAGMA new.quick_check").fetchone()[0] != "ok":
            sys.exit("The copy is damaged, probably because the bike was sending data. Switch the ignition off and pull again.")
        with db:
            db.execute("DELETE FROM packets WHERE session IN (SELECT id FROM new.sessions)")
            db.execute("INSERT OR IGNORE INTO sessions SELECT id FROM new.sessions")
            n = db.execute("INSERT INTO packets SELECT session, ms, data FROM new.packets ORDER BY rowid").rowcount
        print(f"{new.name}: pulled {n} packets from {db.execute('SELECT count(*) FROM new.sessions').fetchone()[0]} connections")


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
    if not (OUT / "raw.db").exists():
        sys.exit("Nothing pulled yet")
    n = 0
    with open(OUT / "fields.csv", "w", newline="") as a, open(OUT / "engine.csv", "w", newline="") as b, \
            contextlib.closing(sqlite3.connect(OUT / "raw.db")) as db:
        fw = csv.writer(a); fw.writerow(["session", "ms", "type", "counter", "field", "hex"])
        ew = csv.DictWriter(b, cols); ew.writeheader()
        session = None
        for sid, ms, data in db.execute("SELECT session, ms, data FROM packets ORDER BY session, rowid"):
            if sid != session:
                session, buf, fuel = sid, bytearray(), ""
            buf += data
            for t, c, fields in frames(buf):
                n += 1; d = dict(fields)
                fw.writerows([sid, ms, f"{t:02X}", c, f"{i:04X}", v.hex().upper()] for i, v in fields)
                if len(d.get(0x023E, b"")) >= 2:
                    fuel = round(int.from_bytes(d[0x023E][:2], "big") * 0.036, 3)
                if len(d.get(0x0001, b"")) >= 33:
                    odo = int.from_bytes(d[0x0048][:4], "big") / 10 if 0x0048 in d else ""
                    ew.writerow(dict(session=sid, ms=ms, **engine(d[0x0001]), odo_km=odo, fuel_lph=fuel))
    print(f"decoded {n} messages -> {OUT}")


if __name__ == "__main__":
    if "--decode" not in sys.argv:
        pull()
    decode()
