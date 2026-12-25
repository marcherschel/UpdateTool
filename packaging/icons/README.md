Icons of the standalone GUI apps (packaging/standalone.sh), all made from
`updatetool-gui/src/main/resources/icon.png` (512x512):

- `UpdateTool-GUI.icns` (macOS): `sips` resizes to 16-512 px plus @2x, then `iconutil -c icns`
- `UpdateTool-GUI.ico` (Windows): PNG frames of 16, 24, 32, 48, 64, 128 and 256 px in one .ico
- `UpdateTool-GUI.png` (Linux): the source image as is

Remake them on a Mac after changing the source image:

```sh
src=updatetool-gui/src/main/resources/icon.png; tmp=$(mktemp -d); mkdir "$tmp/i.iconset"
for s in 16 32 128 256 512; do sips -z $s $s $src --out "$tmp/i.iconset/icon_${s}x${s}.png"; d=$((s*2)); [ $d -le 512 ] && sips -z $d $d $src --out "$tmp/i.iconset/icon_${s}x${s}@2x.png"; done
iconutil -c icns "$tmp/i.iconset" -o packaging/icons/UpdateTool-GUI.icns
for s in 16 24 32 48 64 128 256; do sips -z $s $s $src --out "$tmp/ico_$s.png"; done
python3 - "$tmp" packaging/icons/UpdateTool-GUI.ico <<'PY'
import struct, sys
src, out = sys.argv[1], sys.argv[2]
sizes = [16, 24, 32, 48, 64, 128, 256]
images = [open(f"{src}/ico_{s}.png", "rb").read() for s in sizes]
offset, entries = 6 + 16 * len(sizes), b""
for s, data in zip(sizes, images):
    entries += struct.pack("<BBBBHHII", s % 256, s % 256, 0, 0, 1, 32, len(data), offset)
    offset += len(data)
open(out, "wb").write(struct.pack("<HHH", 0, 1, len(sizes)) + entries + b"".join(images))
PY
cp $src packaging/icons/UpdateTool-GUI.png
```
