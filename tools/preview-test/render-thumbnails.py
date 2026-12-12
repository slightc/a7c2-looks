"""Regenerate bundled /2 previews using the production Java still-image path.
Requires Pillow; run via run.sh WEB_CHECKOUT --thumbnails.
"""
import hashlib
from pathlib import Path
import struct
import subprocess
import sys
import tempfile

from PIL import Image

assets = Path("app/src/main/assets")
original = Image.open(assets / "preview-original.webp").convert("RGB")
with tempfile.TemporaryDirectory() as tmp:
    source, output = Path(tmp) / "source.rgb", Path(tmp) / "output.rgb"
    for packet in sorted(assets.glob("look[1-6].bin")):
        data = packet.read_bytes()
        if data[:8] == b"A7ICLK02":
            data = data[16:16+struct.unpack_from("<i", data, 8)[0]]
        if data[:8] != b"A7F3LOOK":
            continue
        dest = assets / "previews" / (hashlib.sha256(data).hexdigest() + ".jpg")
        with Image.open(dest) as previous:
            size = previous.size
        image = original.resize(size, Image.LANCZOS)
        source.write_bytes(image.tobytes())
        subprocess.check_call(["java", "-cp", sys.argv[1], "app.a7c2.looks.Render",
                               str(packet), str(source), str(output)])
        Image.frombytes("RGB", size, output.read_bytes()).save(
            dest, quality=75, subsampling=2, optimize=True)
        print(packet.name, size, dest.stat().st_size)
