import csv, pathlib, tempfile, unittest
import pull_ccu as p


def frame(t, *fields):
    b = bytes([t, len(fields)]) + b"".join(i.to_bytes(2, "big") + bytes([len(v)]) + v for i, v in fields) + b"\x07"
    return b + bytes([-sum(b) & 255])


class Decode(unittest.TestCase):
    def test_split_packets_noise_and_cut_line(self):
        idle = bytes.fromhex("060500052341BD220000003000005547" "5C00C880800098000000014E00808C8080")
        live = frame(0x55, (1, idle), (0x48, (1001).to_bytes(4, "big")))
        with tempfile.TemporaryDirectory() as d:
            p.OUT = pathlib.Path(d); (p.OUT / "raw").mkdir()
            (p.OUT / "raw" / "ccu-1.csv").write_text(
                f"ms,hex\n1,{frame(0x56, (0x23E, bytes([0, 8]))).hex()}\n2,FF{live[:20].hex()}\n3,{live[20:].hex()}\n4,55A")
            p.decode()
            rows = list(csv.DictReader(open(p.OUT / "engine.csv")))
        self.assertEqual(1, len(rows))
        r = rows[0]
        self.assertEqual(("3", "1541", "0", "55", "100.1", "0.288"), (r["ms"], r["rpm"], r["kmh"], r["coolant_c"], r["odo_km"], r["fuel_lph"]))


if __name__ == "__main__":
    unittest.main()
