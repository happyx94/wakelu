#!/usr/bin/env python3
"""Wakelu build helper (0.4 lane c0): list the manifest's own component classes for the build scripts' dex check.

  python3 tools/manifest_components.py app/src/main/AndroidManifest.xml

Prints one relative class name per line (".clocks.rt.TimerRingService" -> "clocks.rt.TimerRingService"), sorted,
for <application> itself and every direct child of it whose android:name starts with "." (the same set the old
grep collected, now also names with digits/underscores such as ui.x02.*). <activity-alias> entries are NOT classes:
they are skipped, and instead each alias's android:targetActivity must be an <activity> declared in the same
manifest (exit 1 otherwise). Fully-qualified names (other packages) are ignored, as before.
"""
import sys
import xml.etree.ElementTree as ET

A = "{http://schemas.android.com/apk/res/android}"


def main(path: str) -> int:
    app = ET.parse(path).getroot().find("application")
    if app is None:
        print("manifest_components: no <application>", file=sys.stderr)
        return 1
    names, activities, aliases = set(), set(), []
    n = app.get(A + "name", "")
    if n.startswith("."):
        names.add(n[1:])
    for e in app:
        n = e.get(A + "name", "")
        if e.tag == "activity-alias":
            aliases.append((n, e.get(A + "targetActivity", "")))
            continue
        if e.tag == "activity":
            activities.add(n)
        if n.startswith("."):
            names.add(n[1:])
    for alias, target in aliases:
        if not target or target not in activities:
            print(f"manifest_components: activity-alias {alias} targets {target!r}, not an <activity> here",
                  file=sys.stderr)
            return 1
    print("\n".join(sorted(names)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "app/src/main/AndroidManifest.xml"))
