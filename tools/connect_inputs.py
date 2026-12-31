"""Select pinned build inputs. Never patch or install the resource donor's code."""
from contextlib import contextmanager
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
STOCK = ROOT / '互联_10.6.6.apk'
RESOURCES = ROOT / 'inputs/connect-10.6.6-resources.zip'
CLASSES = ROOT / 'inputs/connect-10.6.6-classes.dex'
STOCK_SHA = '8b4d9b26504d7f7fe29ced3617d4a123ee268a3e89262ee8f4ff4ea94701fb29'
RESOURCES_SHA = '0f90890b1005fda07c1ac8bfde48ce977d29b3dd173b90c4f42e1f368b1b6dcb'
DEX_SHA = '29caf2b3c4130cf226976a2a5b421bfa783cb5d06b6954d9560b1c908736842c'


def checked(path, digest):
    data = path.read_bytes()
    if sha256(data).hexdigest() != digest:
        raise ValueError('Unexpected Connect input: ' + str(path))
    return data


def resources():
    # A mismatched primary input is an error. The split path is only for
    # workspaces where that file is missing and both other inputs are known.
    if STOCK.exists():
        checked(STOCK, STOCK_SHA)
        return STOCK
    checked(RESOURCES, RESOURCES_SHA)
    return RESOURCES


@contextmanager
def code_archive(assets):
    if assets == STOCK:
        yield STOCK
        return
    if assets != RESOURCES:
        raise ValueError('Unrecognized Connect resource path')
    # Both the patcher and the stock-comparison tests read a ZIP entry.
    # Pass a DEX-only archive, not a reassembled or re-signed input APK.
    with TemporaryDirectory() as work:
        path = Path(work) / 'stock-dex.zip'
        with ZipFile(path, 'w') as z:
            z.writestr('classes.dex', checked(CLASSES, DEX_SHA))
        yield path
