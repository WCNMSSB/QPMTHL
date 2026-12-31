"""Source archive privacy regression. Never alter the working handoff."""
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from tools.release import source_bytes


class ReleaseTest(unittest.TestCase):
    def test_scrub_only_archive_copy(self):
        endpoints = [b"192.168." + b"10.7", b"10." + b"2.33.4",
                     b"172." + b"16.20.5", b"172." + b"31.99.6",
                     b"192.168." + b"42.x", b"10." + b"21.1.X"]
        example = b"203.0." + b"113.1"
        doc = (b"SERIAL=" + endpoints[0] + b":5555\n> " + endpoints[1] + b":5555\n" +
               b" ".join(endpoints[2:]) + b" " + example + b":45000\nversion 1.0.0.54\n")
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "项目交接.md"
            p.write_bytes(doc)
            public = source_bytes(p)
            for addr in endpoints + [example]:
                self.assertNotIn(addr, public)
            self.assertEqual(public.count(b"ADB_HOST"), len(endpoints)+1)
            self.assertIn(b"1.0.0.54", public)
            self.assertEqual(source_bytes(p), public)
            self.assertEqual(p.read_bytes(), doc)
            p.write_bytes(public)
            self.assertEqual(source_bytes(p), public)


if __name__ == "__main__":
    unittest.main()
