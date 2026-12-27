import contextlib, csv, io, pathlib, sqlite3, tempfile, unittest
import pull_ccu as p


def frame(t, *fields):
    b = bytes([t, len(fields)]) + b"".join(i.to_bytes(2, "big") + bytes([len(v)]) + v for i, v in fields) + b"\x07"
    return b + bytes([-sum(b) & 255])


IDLE = bytes.fromhex("060500052341BD2200000030000055475C00C880800098000000014E00808C8080")
LIVE = frame(0x55, (1, IDLE), (0x48, (1001).to_bytes(4, "big")))
FUEL = frame(0x56, (0x23E, bytes([0, 8])))


def phone_db(path, packets):
    path.unlink(missing_ok=True)
    with contextlib.closing(sqlite3.connect(path)) as db, db:
        db.execute("CREATE TABLE sessions (id INTEGER PRIMARY KEY)")
        db.execute("CREATE TABLE packets (session INTEGER NOT NULL, ms INTEGER NOT NULL, data BLOB NOT NULL)")
        db.executemany("INSERT OR IGNORE INTO sessions VALUES (?)", [(s,) for s, _, _ in packets])
        db.executemany("INSERT INTO packets VALUES (?, ?, ?)", packets)


class Pull(unittest.TestCase):
    def setUp(self):
        t = tempfile.TemporaryDirectory(); self.addCleanup(t.cleanup)
        self.dir = pathlib.Path(t.name); p.OUT = self.dir / "out"

    def load(self, packets):
        phone_db(self.dir / "raw.db", packets)
        with contextlib.redirect_stdout(io.StringIO()):
            p.merge(self.dir / "raw.db"); p.decode()
        with open(p.OUT / "engine.csv") as f:
            return list(csv.DictReader(f))

    def test_split_packets_and_noise(self):
        r, = self.load([(1, 1, FUEL), (1, 2, b"\xff" + LIVE[:20]), (1, 3, LIVE[20:])])
        self.assertEqual(("3", "1541", "0", "55", "100.1", "0.288"), (r["ms"], r["rpm"], r["kmh"], r["coolant_c"], r["odo_km"], r["fuel_lph"]))

    def test_pulls_add_up_without_duplicates(self):
        self.load([(1, 1, LIVE)])
        self.assertEqual(["1", "1"], [r["session"] for r in self.load([(1, 1, LIVE), (1, 2, LIVE)])])  # grew
        self.assertEqual(["1", "1", "9"], [r["session"] for r in self.load([(9, 9, LIVE)])])  # phone was cleared


if __name__ == "__main__":
    unittest.main()
