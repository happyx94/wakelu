#!/usr/bin/env python3
"""Lane T (Wakelu 1.1 theme foundation): generate the widget colour-role resources, the per-mode switch drawables and
the WidgetPalette role table from tokens.json. Local, read tokens + write files in the given tree only.

  python3 gen_theme_11.py <tokens.json> <tree>

Writes (in <tree>/app/src/main):
  res/values/colors_widget_11.xml        w_<mode>_<role> for mode in day, night, wall_d, wall_n (fixed) + auto, wall (day)
  res/values-night/colors_widget_11.xml  auto, wall night overrides
  res/drawable/w_sw_track_<m>.xml, w_sw_thumb_<m>.xml for the 6 modes
and prints the Kotlin role table for WidgetPalette (pasted by hand, checked by the v10-wtheme suite).
"""
import json, os, sys

ROLES = ["card", "text", "text2", "accent", "disc", "on_disc", "container", "on_container", "container2", "pill_disc",
         "pill_icon", "tonal", "on_tonal", "sw_on_track", "sw_on_thumb", "sw_off_fill", "sw_off_outline", "sw_off_thumb",
         "warn", "warn_bg", "divider"]
MODES = ["auto", "day", "night", "wall", "wall_d", "wall_n"]
WARN = ("warn", "warn_bg", "divider")


def argb(h):
    h = h.lstrip('#').upper()
    return '#FF' + h if len(h) == 6 else '#' + h


def main(tokens, tree):
    t = json.load(open(tokens))
    th = t['themes']
    db, wp = th['wakelu'], th['wallpaper']
    for r in ROLES:
        assert r in db['day'] and r in db['night'], r
        if r not in WARN:
            assert r in wp['day'] and r in wp['night'], r
    res = os.path.join(tree, 'app/src/main/res')
    head = ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Wakelu 1.1 lane T (theme foundation). GENERATED from tokens.json by\n'
            '     gen_theme_11.py; the v10-wtheme JVM suite fails the build if a value drifts from tokens.json.\n'
            '     w_<mode>_<role>: day / night = the fixed Wakelu hexes; wall_d / wall_n = the fixed Wallpaper-colors tones\n'
            '     (system dynamic palette; the gallery\'s forced previews); auto / wall = day here, night in values-night.\n'
            '     Wallpaper warn / warn_bg / divider = the Wakelu hexes of the matching day / night state (tokens.json warn_from).\n'
            '     Legacy 1.0 names (w_light_* / w_dark_* / w_auto_bg / w_wall_bg) are aliases in colors_widget.xml. -->\n')
    day = [head, '<resources>\n']
    for m, src in (('day', db['day']), ('night', db['night'])):
        day.append(f'    <!-- {m}: Wakelu fixed hex -->\n')
        for r in ROLES:
            day.append(f'    <color name="w_{m}_{r}">{argb(src[r]["hex"])}</color>\n')
    for m, src, dn in (('wall_d', wp['day'], 'day'), ('wall_n', wp['night'], 'night')):
        day.append(f'    <!-- {m}: Wallpaper colors, fixed {dn} tones -->\n')
        for r in ROLES:
            if r in WARN:
                day.append(f'    <color name="w_{m}_{r}">@color/w_{dn}_{r}</color>\n')
            else:
                day.append(f'    <color name="w_{m}_{r}">{src[r]["res"]}</color>   <!-- {src[r]["tone"]} -->\n')
    night = [head.replace('GENERATED', 'GENERATED (night overrides)'), '<resources>\n']
    for m, d, n in (('auto', 'day', 'night'), ('wall', 'wall_d', 'wall_n')):
        day.append(f'    <!-- {m}: follows dark mode (values-night: w_{n}_*) -->\n')
        night.append(f'    <!-- {m} at night -->\n')
        for r in ROLES:
            day.append(f'    <color name="w_{m}_{r}">@color/w_{d}_{r}</color>\n')
            night.append(f'    <color name="w_{m}_{r}">@color/w_{n}_{r}</color>\n')
    day.append('</resources>\n'); night.append('</resources>\n')
    open(os.path.join(res, 'values/colors_widget_11.xml'), 'w').write(''.join(day))
    open(os.path.join(res, 'values-night/colors_widget_11.xml'), 'w').write(''.join(night))

    sw = t['switch']
    assert (sw['track_w'], sw['track_h'], sw['track_radius'], sw['outline_off'], sw['thumb_box'],
            sw['thumb_on_diameter'], sw['thumb_off_diameter']) == (48, 24, 12, 1.5, 24, 18, 12), sw
    for m in MODES:
        track = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Wakelu 1.1 lane T, spec WIDGET_DESIGN_1.1 b.5 (GENERATED, gen_theme_11.py). Switch track, mode "{m}": on = a filled
     track (w_{m}_sw_on_track); off = "hollow": the card-coloured fill w_{m}_sw_off_fill + a 1.5dp outline
     w_{m}_sw_off_outline. 24dp tall; the 48dp width comes from switchMinWidth (= 2 x the 24dp thumb box), so the track is
     48x24dp, radius 12, the same box as w_sw_ring / w_sw_ring_solid / w_sw_locked. Swapped in by Ink.switchSlot
     (setTrackResource); the layouts' android:track is w_sw_track (= the wall variant). -->
<selector xmlns:android="http://schemas.android.com/apk/res/android">
    <item android:state_checked="true">
        <shape android:shape="rectangle">
            <size android:height="24dp" />
            <corners android:radius="12dp" />
            <solid android:color="@color/w_{m}_sw_on_track" />
        </shape>
    </item>
    <item>
        <shape android:shape="rectangle">
            <size android:height="24dp" />
            <corners android:radius="12dp" />
            <solid android:color="@color/w_{m}_sw_off_fill" />
            <stroke android:width="1.5dp" android:color="@color/w_{m}_sw_off_outline" />
        </shape>
    </item>
</selector>
'''
        thumb = f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Wakelu 1.1 lane T, spec WIDGET_DESIGN_1.1 b.5 (GENERATED, gen_theme_11.py). Switch thumb, mode "{m}": each state is a
     24x24dp layer-list (a transparent 24dp sizing oval + the visible oval), NOT an <inset> (1.0 W4 R4-M1: an InsetDrawable
     reports optical insets and the framework Switch then shrinks the track). on = 18dp disc (inset 3dp)
     w_{m}_sw_on_thumb; off = 12dp disc (inset 6dp) w_{m}_sw_off_thumb. Disc centres at x = 12 / 36 of the 48dp track. -->
<selector xmlns:android="http://schemas.android.com/apk/res/android">
    <item android:state_checked="true">
        <layer-list>
            <item android:width="24dp" android:height="24dp">
                <shape android:shape="oval">
                    <solid android:color="#00000000" />
                </shape>
            </item>
            <item android:left="3dp" android:top="3dp" android:right="3dp" android:bottom="3dp">
                <shape android:shape="oval">
                    <solid android:color="@color/w_{m}_sw_on_thumb" />
                </shape>
            </item>
        </layer-list>
    </item>
    <item>
        <layer-list>
            <item android:width="24dp" android:height="24dp">
                <shape android:shape="oval">
                    <solid android:color="#00000000" />
                </shape>
            </item>
            <item android:left="6dp" android:top="6dp" android:right="6dp" android:bottom="6dp">
                <shape android:shape="oval">
                    <solid android:color="@color/w_{m}_sw_off_thumb" />
                </shape>
            </item>
        </layer-list>
    </item>
</selector>
'''
        open(os.path.join(res, f'drawable/w_sw_track_{m}.xml'), 'w').write(track)
        open(os.path.join(res, f'drawable/w_sw_thumb_{m}.xml'), 'w').write(thumb)

    def camel(r):
        p = r.split('_'); return p[0] + ''.join(x.capitalize() for x in p[1:])
    print('    // GENERATED by gen_theme_11.py (role order = Roles constructor)')
    for m in MODES:
        args = ', '.join(f'R.color.w_{m}_{r}' for r in ROLES)
        print(f'    private val {m.upper()} = Roles(Mode.{m.upper()}, {args},\n'
              f'        R.drawable.w_sw_track_{m}, R.drawable.w_sw_thumb_{m})')
    print('    // Roles(' + ', '.join(camel(r) for r in ROLES) + ', track, thumb)')


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
