#!/usr/bin/env bash
# Generates the per-activity drawables (icon backgrounds, glow rings, done state,
# pills, header dots, progress bars) so colours stay perfectly consistent.
set -euo pipefail
cd "$(dirname "$0")/.."
REPO_ROOT="$PWD"

OUT=app/src/main/res/drawable
mkdir -p "$OUT"

declare -A COLORS=(
  [walk]=F5B942
  [study]=F06470
  [eat]=36B779
  [sleep]=A78BFA
  [other]=94A3B8
)

HEADER='<?xml version="1.0" encoding="utf-8"?>'

for name in walk study eat sleep other; do
  c=${COLORS[$name]}

  # Plain circular icon button.
  cat > "$OUT/icbg_${name}.xml" <<EOF
$HEADER
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#${c}" />
</shape>
EOF

  # Glowing outer ring shown while the activity is active (layered soft rings, no blur).
  cat > "$OUT/icbg_${name}_glow.xml" <<EOF
$HEADER
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item>
        <shape android:shape="oval">
            <solid android:color="#1F${c}" />
        </shape>
    </item>
    <item>
        <shape android:shape="oval">
            <stroke android:width="2dp" android:color="#59${c}" />
        </shape>
    </item>
    <item>
        <shape android:shape="oval">
            <stroke android:width="1dp" android:color="#8F${c}" />
        </shape>
    </item>
</layer-list>
EOF

  # Completed state: dimmed tinted circle.
  cat > "$OUT/icbg_${name}_done.xml" <<EOF
$HEADER
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item android:left="2dp" android:top="2dp" android:right="2dp" android:bottom="2dp">
        <shape android:shape="oval">
            <solid android:color="#33${c}" />
            <stroke android:width="1dp" android:color="#55${c}" />
        </shape>
    </item>
</layer-list>
EOF

  # ACTIVE pill background.
  cat > "$OUT/pill_${name}.xml" <<EOF
$HEADER
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <corners android:radius="20dp" />
    <solid android:color="#2E${c}" />
</shape>
EOF

  # Header dot.
  cat > "$OUT/dot_${name}.xml" <<EOF
$HEADER
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#${c}" />
</shape>
EOF

  # Progress bar: track + clipped fill in the activity colour.
  cat > "$OUT/bar_${name}.xml" <<EOF
$HEADER
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item android:id="@android:id/background">
        <shape android:shape="rectangle">
            <corners android:radius="3dp" />
            <solid android:color="#14FFFFFF" />
        </shape>
    </item>
    <item android:id="@android:id/progress">
        <clip>
            <shape android:shape="rectangle">
                <corners android:radius="3dp" />
                <solid android:color="#${c}" />
            </shape>
        </clip>
    </item>
</layer-list>
EOF
done

echo "generated per-activity drawables:"
ls "$OUT" | wc -l
