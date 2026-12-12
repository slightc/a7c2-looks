#!/bin/sh
# Requires Node 22+, Python 3, JDK 11+, and full git history for the old comparison.
set -eu
cd "$(dirname "$0")/../.."
web=$(realpath "${1:?usage: tools/preview-test/run.sh /path/to/sony-look-lab}")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
src=app/src/main/java/app/a7c2/looks
# Extract the Android-independent packet helpers verbatim; no Android SDK or device required.
python3 - "$src/LookCodec.java" "$tmp/LookCodec.java" <<'PY'
import re,sys
s=open(sys.argv[1]).read()
names=['color','hasIcon','isFull','starts','ascii']
methods=[]
for name in names:
    m=re.search(r'^    (?:private )?static [^\n]+\b'+name+r'\([^\n]*\)\s*\{',s,re.M)
    start=m.start();end=m.end();depth=1
    while depth:
        if s[end]=='{':depth+=1
        elif s[end]=='}':depth-=1
        end+=1
    methods.append(s[start:end])
fields=[line for line in s.splitlines() if 'byte[] ICON =' in line or 'byte[] FULL =' in line]
open(sys.argv[2],'w').write('package app.a7c2.looks;\nimport java.nio.*;\nimport java.nio.charset.StandardCharsets;\nimport java.util.Arrays;\nfinal class LookCodec {\n'+'\n'.join(fields+methods)+'\n}\n')
PY
git show faba47ff7bde33821483306ad194961bb54204e8:"$src/PreviewColor.java" | sed 's/PreviewColor/OldPreviewColor/g' > "$tmp/OldPreviewColor.java"
git show faba47ff7bde33821483306ad194961bb54204e8:"$src/LookLut.java" | sed 's/LookLut/OldLookLut/g; s/PreviewColor/OldPreviewColor/g' > "$tmp/OldLookLut.java"
javac -d "$tmp" "$tmp/OldLookLut.java" "$tmp/LookCodec.java" "$tmp/OldPreviewColor.java" tools/preview-test/Probe.java tools/preview-test/Render.java "$src/NativeLook.java" "$src/LatentGrid.java" "$src/PreviewColor.java" "$src/LookLut.java" "$src/LiveAdjustments.java"
node "$web/tests/a7look.cjs"
for p in app/src/main/assets/look[1-6].bin; do
    echo "$p"
    node tools/preview-test/reference.cjs "$web" "$p" "$tmp/ref"
    java -cp "$tmp" app.a7c2.looks.Probe "$p" > "$tmp/java"
    python3 tools/preview-test/metrics.py "$tmp/ref" "$tmp/java"
done

if [ "${2:-}" = --thumbnails ]; then
    python3 tools/preview-test/render-thumbnails.py "$tmp"
fi
