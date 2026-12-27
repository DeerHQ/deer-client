#!/bin/sh
# Rigenera le icone dell'applicazione da app-desktop/src/packaging/icons/icon.svg.
# Solo su macOS: usa Google Chrome (rendering dell'SVG con gli angoli trasparenti, che qlmanage
# riempie di bianco), sips e iconutil.
# Scrive app-desktop/src/packaging/icons/deer-client.{icns,ico,png} e le icone della finestra
# in app-desktop/src/main/resources/deer/client/app/icons/.
set -eu
cd "$(dirname "$0")/.."
SRC=app-desktop/src/packaging/icons/icon.svg
OUT=app-desktop/src/packaging/icons
RES=app-desktop/src/main/resources/deer/client/app/icons
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

CHROME=${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}
BASE="$WORK/icon.png"
"$CHROME" --headless --disable-gpu --hide-scrollbars --force-device-scale-factor=1 --window-size=1024,1024 \
  --user-data-dir="$WORK/chrome" --default-background-color=00000000 --screenshot="$BASE" "file://$PWD/$SRC" 2>/dev/null
[ -s "$BASE" ] || { echo "Chrome non ha disegnato $SRC" >&2; exit 1; }

mkdir -p "$WORK/deer-client.iconset" "$RES"
for s in 16 32 128 256 512; do
  sips -z $s $s "$BASE" --out "$WORK/deer-client.iconset/icon_${s}x${s}.png" >/dev/null
  d=$((s * 2))
  sips -z $d $d "$BASE" --out "$WORK/deer-client.iconset/icon_${s}x${s}@2x.png" >/dev/null
done
iconutil -c icns -o "$OUT/deer-client.icns" "$WORK/deer-client.iconset"

for s in 16 24 32 48 64 128 256; do
  sips -z $s $s "$BASE" --out "$WORK/ico-$s.png" >/dev/null
done
python3 -I scripts/png-to-ico.py "$OUT/deer-client.ico" "$WORK"/ico-16.png "$WORK"/ico-24.png \
  "$WORK"/ico-32.png "$WORK"/ico-48.png "$WORK"/ico-64.png "$WORK"/ico-128.png "$WORK"/ico-256.png

sips -z 512 512 "$BASE" --out "$OUT/deer-client.png" >/dev/null
for s in 16 32 64 128 256; do
  sips -z $s $s "$BASE" --out "$RES/icon-$s.png" >/dev/null
done
echo "Icone scritte in $OUT e $RES"
