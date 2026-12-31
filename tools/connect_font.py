"""Keep Connect's original panel and glyphs, with its font next to the app.

The stock C++ constructor copies 32 bytes and emits the trailing ".ttf"
separately. Keep the exact byte count, extension and all instructions intact.
"""
import hashlib
from pathlib import Path
import tempfile

if __package__:
    from .pico_stack import Partition, payload
else:
    from pico_stack import Partition, payload

SERVER = "lib/arm64-v8a/libstreaming_server.so"
ICON = "assets/font/fa_solid_900.ttf"
STOCK_PATH = "/system/fonts/PICOSansSC-Regular.ttf"
PANEL_PATH = "/system/app/QPHConnect/PICOSansR.ttf"
FONT_ENTRY = PANEL_PATH.lstrip("/")
SERVER_SHA = "10004fe4ca4ae2fbc59b6ac6d319b7ccb6094749d5faed10438cfd5bf4386f92"
PATCHED_SHA = "6d2e5ceb22f5dde6a629c714343ebd7b1713fca6e0bfc5e23bade536b821cc59"
FONT_SHA = "0a396488edcfe1afd0b70cd6c127a285de03aa66a613dc2a97a13a93c0d3022f"
ICON_SHA = "f9d6933d04c59a42aca30bd88eec38bb9cbeb69b1547fd550ef73eba0bce7a1a"


def checked(data, expected, name):
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError("Unexpected Connect panel input: " + name)
    return data


def redirect(server):
    checked(server, SERVER_SHA, SERVER)
    old, new = (path.encode("ascii") + b"\0" for path in (STOCK_PATH, PANEL_PATH))
    if (len(old) != 37 or len(new) != len(old) or old[32:] != new[32:] or
            server.count(old) != 1 or server.find(old) != 0x24C5EF or new in server):
        raise ValueError("Expected one fixed-length panel font path")
    return checked(server.replace(old, new, 1), PATCHED_SHA, SERVER)


def extract_font(ota):
    """Verify the user's original PICO font without installing a system font."""
    with Path(ota).open("rb") as stream, tempfile.TemporaryDirectory() as tmp:
        base, parts = payload(stream)
        image = Partition(stream, base, parts["system"], Path(tmp) / "system.img")
        return checked(bytes(image.read(STOCK_PATH)), FONT_SHA, STOCK_PATH)
