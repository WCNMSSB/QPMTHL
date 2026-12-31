"""Guard the paired VR font and Connect library, including old module checks."""
from contextlib import redirect_stdout
from hashlib import sha256
from io import BytesIO, StringIO
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import patch
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from tools import check_quest, connect_inputs, connect_font as panel


def package(code, font=None):
    out = BytesIO()
    with ZipFile(out, "w") as z:
        z.writestr("module.prop", "versionCode=" + str(code) + "\n")
        for name, _ in check_quest.APPS.values():
            z.writestr(f"system/app/{name}/{name}.apk", name)
        if font is not None:
            z.writestr(panel.FONT_ENTRY, font)
    return out


class ConnectFontTest(unittest.TestCase):
    def test_stock_library_and_icon_are_pinned(self):
        with ZipFile(connect_inputs.resources()) as apk:
            raw = apk.read(panel.SERVER)
            self.assertEqual(sha256(apk.read(panel.ICON)).hexdigest(), panel.ICON_SHA)
        result = panel.redirect(raw)
        self.assertEqual(len(result), len(raw))
        self.assertEqual(len(panel.PANEL_PATH), 36)
        self.assertEqual(result.replace(panel.PANEL_PATH.encode(), panel.STOCK_PATH.encode()), raw)
        with self.assertRaises(ValueError):
            panel.redirect(result)
        with self.assertRaises(ValueError):
            panel.redirect(raw[:-1])

    def test_reject_missing_or_wrong_panel(self):
        for font in (None, b"", b"incorrect"):
            with self.subTest(font=font), self.assertRaises(ValueError):
                check_quest.load_hashes(package(12, font))
        self.assertNotIn(panel.PANEL_PATH, check_quest.load_hashes(package(11)))
        fake = b"test"
        digest = sha256(fake).hexdigest()
        with patch.object(check_quest, "FONT_SHA", digest):
            self.assertEqual(check_quest.load_hashes(package(12, fake))[panel.PANEL_PATH], digest)

    def test_mount_must_match_both_files(self):
        path = "/system/app/QPHConnect/QPHConnect.apk"
        tracker = "/system/app/QPHTracker/QPHTracker.apk"
        expected = {path: "connect", tracker: "tracker", panel.PANEL_PATH: "font"}
        properties = {"ro.product.device": "eureka", "ro.build.version.sdk": "34",
                      "ro.product.cpu.abi": "arm64-v8a", "sys.boot_completed": "1"}
        values = {"get-state": "device", "shell dumpsys battery": "level: 80\nscale: 100",
                  "shell pm list packages -u": "package:android",
                  "shell pm path com.picovr.picostreamassistant": "package:" + path,
                  "shell pm path com.pvr.swift": "package:" + tracker}
        for key, value in properties.items():
            values["shell getprop " + key] = value
        for name, (_, activity) in check_quest.APPS.items():
            component = name + "/" + activity
            values["shell cmd package resolve-activity --brief --user current -n " + component] = component
        for filename, digest in expected.items():
            values["shell sha256sum " + filename] = digest

        def run(cmd, **kwargs):
            self.assertEqual(cmd[:3], ["adb", "-s", "test"])
            return subprocess.CompletedProcess(cmd, 0, values.get(" ".join(cmd[3:]), ""))

        with patch.object(check_quest, "load_hashes", return_value=expected), \
                patch.object(check_quest.subprocess, "run", run), redirect_stdout(StringIO()):
            self.assertEqual(check_quest.check("test", "module"), 0)
            for actual in ("", "wrong"):
                values["shell sha256sum " + panel.PANEL_PATH] = actual
                self.assertEqual(check_quest.check("test", "module"), 5)
