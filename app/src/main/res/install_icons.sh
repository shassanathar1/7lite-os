#!/bin/sh
# SmartX icon installer. Run INSIDE your app's res folder:
#   app/src/main/res/
# Usage:  sh install_icons.sh [smartx_icons.zip]
ZIP="${1:-smartx_icons.zip}"
[ -f "$ZIP" ] || { echo "Zip not found: $ZIP (put it in this folder)"; exit 1; }
[ -d "values" ] || echo "Warning: no 'values' folder here. Are you inside the res folder?"
# remove old launcher icons (any format) so they don't clash with the new PNGs
for d in mipmap-*; do
  [ -d "$d" ] && rm -f "$d"/ic_launcher*.webp "$d"/ic_launcher*.png "$d"/ic_launcher*.xml
done
unzip -o "$ZIP" -d . && echo "Done. SmartX icons installed." && \
  rm -f "$ZIP" && echo "Zip removed. Now Sync/Rebuild the project."
