"""Offline checks for the Connect 2D-window sizing arithmetic and manifest."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
NS = "{http://schemas.android.com/apk/res/android}"


def dp_to_px(dp: float, density: float) -> int:
    """Stock w2.f.e(Context,float): (int)(density * dp + 0.5f)."""
    return int(density * dp + 0.5)


def stock_desktop_window(width_px: int, height_px: int, density: float):
    """DesktopActivity.resizeView video size plus the stock 48dp toolbar."""
    if width_px < 640:
        window_width = dp_to_px(max(width_px, 640), density)
    else:
        window_width = width_px
    toolbar = dp_to_px(48, density)
    return window_width, height_px + toolbar, toolbar


class ConnectWindowTest(unittest.TestCase):
    def test_desktop_at_1920x1080_and_quest_density(self):
        density = 200 / 160  # Quest 3 system.img ro.sf.lcd_density=200
        width, height, toolbar = stock_desktop_window(1920, 1080, density)
        self.assertEqual((width, height, toolbar), (1920, 1140, 60))
        self.assertEqual((width / density, height / density), (1536, 912))
        self.assertEqual(1920 * 9, 1080 * 16)
        # Horizon OS panel limits: 320..1600 dp wide, 500..960 dp tall.
        self.assertTrue(320 <= 1536 <= 1600)
        self.assertTrue(500 <= 912 <= 960)

    def test_low_width_and_560dpi_units(self):
        self.assertEqual(stock_desktop_window(500, 300, 1.25)[:2], (800, 360))
        density = 560 / 160
        # The 560dpi resource variant stores the same numbers as px for
        # dp_48 (measured toolbar 48px), while the runtime fallback is 48dp.
        self.assertEqual(dp_to_px(48, density), 168)
        self.assertEqual(stock_desktop_window(1920, 1080, density)[1], 1248)
        self.assertEqual(1080 + 48, 1128)

    def test_manifest_defaults_and_reflow(self):
        tree = ET.parse(ROOT / "manifests/connect/AndroidManifest.xml")
        activities = {}
        for activity in tree.getroot().iter("activity"):
            name = activity.get(NS + "name")
            layout = activity.find("layout")
            size = None
            if layout is not None:
                size = (layout.get(NS + "defaultWidth"), layout.get(NS + "defaultHeight"))
            activities[name] = (activity.get(NS + "resizeableActivity"), size)
        expected = {
            "com.picovr.picostreamassistant.ui.MainActivity": ("true", ("1154.4dp", "737.6dp")),
            "com.picovr.picostreamassistant.ui.DesktopActivity": ("true", ("1548dp", "960dp")),
            "com.picovr.picostreamassistant.ui.SplashActivity": ("true", ("1548dp", "960dp")),
            "com.picovr.picostreamassistant.ui.ControllerRemindActivity": ("true", ("960dp", "720dp")),
            "com.picoxr.streaming.deviceservice.ui.activity.SwiftCalibratingTipsActivity":
                ("true", ("960dp", "540dp")),
            "com.picoxr.streaming.deviceservice.ui.activity.StreamAuthorityActivity":
                ("true", ("960dp", "640dp")),
        }
        for name, value in expected.items():
            self.assertEqual(activities.get(name), value, name)
        self.assertEqual(activities["com.picoxr.streaming.deviceservice.StreamingGameActivity"],
                         (None, None))


if __name__ == "__main__":
    unittest.main()
