"""Convert an Android VectorDrawable XML (the subset Wakelu uses) to SVG, so previews are rendered from the
exact files that ship in the APK. Supports <vector>, <group> (translate/scale/rotate/pivot), <path> with
pathData, fillColor, fillAlpha, fillType, strokeColor, strokeAlpha, strokeWidth, strokeLineCap, strokeLineJoin.
Anything else raises, so an unsupported feature can't slip through unseen."""
import sys
import xml.etree.ElementTree as ET

A = "{http://schemas.android.com/apk/res/android}"
PATH_ATTRS = {"pathData", "fillColor", "fillAlpha", "fillType", "strokeColor", "strokeAlpha", "strokeWidth",
              "strokeLineCap", "strokeLineJoin", "name"}
GROUP_ATTRS = {"translateX", "translateY", "scaleX", "scaleY", "rotation", "pivotX", "pivotY", "name"}
VEC_ATTRS = {"width", "height", "viewportWidth", "viewportHeight", "tint", "autoMirrored", "name"}


def color(c, alpha=1.0, override=None):
    if override is not None:
        c = override
    c = c.strip()
    if not c.startswith("#"):
        raise ValueError(f"unsupported color {c}")
    h = c[1:]
    if len(h) == 8:
        a, rgb = int(h[:2], 16) / 255, h[2:]
    elif len(h) == 6:
        a, rgb = 1.0, h
    else:
        raise ValueError(f"unsupported color {c}")
    return f"#{rgb}", a * alpha


def attrs(el, allowed):
    out = {}
    for k, v in el.attrib.items():
        if not k.startswith(A):
            continue
        k = k[len(A):]
        if k not in allowed:
            raise ValueError(f"unsupported attribute {k} on <{el.tag}>")
        out[k] = v
    return out


def convert(xml_text, tint=None):
    """tint: optional '#RRGGBB' that replaces every fill/stroke colour (themed-icon simulation)."""
    root = ET.fromstring(xml_text)
    if root.tag != "vector":
        raise ValueError("root is not <vector>")
    va = attrs(root, VEC_ATTRS)
    vw, vh = float(va["viewportWidth"]), float(va["viewportHeight"])

    def walk(el):
        parts = []
        for ch in el:
            if ch.tag == "path":
                pa = attrs(ch, PATH_ATTRS)
                s = [f'd="{pa["pathData"]}"']
                if "fillColor" in pa:
                    col, a = color(pa["fillColor"], float(pa.get("fillAlpha", 1)), tint)
                    s.append(f'fill="{col}" fill-opacity="{a:.4f}"')
                else:
                    s.append('fill="none"')
                s.append('fill-rule="%s"' % ("evenodd" if pa.get("fillType", "nonZero") == "evenOdd" else "nonzero"))
                if "strokeColor" in pa:
                    col, a = color(pa["strokeColor"], float(pa.get("strokeAlpha", 1)), tint)
                    s.append(f'stroke="{col}" stroke-opacity="{a:.4f}" stroke-width="{pa.get("strokeWidth", "0")}"')
                    s.append(f'stroke-linecap="{pa.get("strokeLineCap", "butt")}" '
                             f'stroke-linejoin="{pa.get("strokeLineJoin", "miter")}"')
                parts.append("<path " + " ".join(s) + "/>")
            elif ch.tag == "group":
                ga = attrs(ch, GROUP_ATTRS)
                px, py = float(ga.get("pivotX", 0)), float(ga.get("pivotY", 0))
                tf = (f'translate({ga.get("translateX", 0)},{ga.get("translateY", 0)}) '
                      f'translate({px},{py}) rotate({ga.get("rotation", 0)}) '
                      f'scale({ga.get("scaleX", 1)},{ga.get("scaleY", 1)}) translate({-px},{-py})')
                parts.append(f'<g transform="{tf}">' + walk(ch) + "</g>")
            else:
                raise ValueError(f"unsupported element <{ch.tag}>")
        return "".join(parts)

    return vw, vh, walk(root)


def to_svg(xml_text, tint=None):
    vw, vh, body = convert(xml_text, tint)
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {vw:g} {vh:g}" '
            f'width="{vw:g}" height="{vh:g}">{body}</svg>')


if __name__ == "__main__":
    print(to_svg(open(sys.argv[1]).read()))
