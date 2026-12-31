"""Writes the Ghost Cable TV logo SVGs from art/mark.svg (art/make_mark.py) and the name. Letters are outlines of the app's Inter, so nothing needs the font afterwards.
Needs: pip install fonttools. Then run art/render.sh."""
import os
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

HERE = os.path.dirname(os.path.abspath(__file__))
font = TTFont(os.path.join(HERE, "../app/src/main/res/font/inter.ttf"))
if "fvar" in font:
    axes = {a.axisTag: a.defaultValue for a in font["fvar"].axes}
    axes["wght"] = 700
    font = instantiateVariableFont(font, axes)
glyphs, cmap, upm = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm

def word(text, x, y, size):
    pen, k = SVGPathPen(glyphs, lambda v: f"{v:.2f}".rstrip("0").rstrip(".")), size / upm
    for ch in text:
        g = cmap[ord(ch)]
        glyphs[g].draw(TransformPen(pen, (k, 0, 0, -k, x, y)))
        x += (glyphs[g].width - upm * .02) * k
    return pen.getCommands(), x

MARK = open(os.path.join(HERE, "mark.svg")).read().split(">", 1)[1].rsplit("</svg>", 1)[0].strip()
def badge(x, y, size): return f'<g transform="translate({x},{y}) scale({size / 512:g})">{MARK}</g>'
def paths(*parts): return "".join(f'<path d="{d}" fill="{c}"/>' for d, c in parts)

# One line, then two lines (for the corners of the app's screens): the badge takes the first 200 units.
def line(name, accent):
    a, end = word("Ghost Cable", 214, 158, 160)
    b, end = word("TV", end + 32, 158, 160)
    return paths((a, name), (b, accent)), round(end) + 2

def stacked(name, accent):
    a, e1 = word("Ghost", 210, 94, 104)
    b, e2 = word("Cable", 210, 184, 104)
    c, e2 = word("TV", e2 + 20, 184, 104)
    return paths((a + b, name), (c, accent)), round(max(e1, e2)) + 2

def save(name, w, h, body):
    open(os.path.join(HERE, name), "w").write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w:g} {h:g}">{body}</svg>\n')

LIGHT, GLOW, INK, DEEP = "#f0fffe", "#5ff0ea", "#071417", "#087f86"
BG = ('<defs><radialGradient id="g" cx=".{2}" cy=".5" r=".8"><stop offset="0" stop-color="#0f4a50"/><stop offset=".55" stop-color="#081c20"/>'
      '<stop offset="1" stop-color="#030809"/></radialGradient></defs><rect width="{0}" height="{1}" fill="url(#g)"/>')
H = 200
body, W = line(LIGHT, GLOW)
save("logo_name.svg", W, H, body)  # the lettering alone: the opening animation draws the badge itself
save("logo.svg", W, H, badge(0, 0, H) + body)
for name, colours in (("logo_stacked", (LIGHT, GLOW)), ("logo_stacked_on_light", (INK, DEEP))):
    body, w = stacked(*colours)
    save(name + ".svg", w, H, badge(0, 0, H) + body)
body, w = stacked(LIGHT, GLOW)
s = 1060 / w
save("banner.svg", 1280, 720, BG.format(1280, 720, 30) + f'<g transform="translate(110,{360-100*s:.1f}) scale({s:.4f})">{badge(0, 0, H)}{body}</g>')
# The app icon: the ghost in a glowing ring. The mark's own circle is 281 round (262, 263).
def ringed(c, r, w, plate):
    s = .84 * (r - w) / 281
    return (f'<circle cx="{c}" cy="{c}" r="{r - w / 2:g}" fill="{plate}" stroke="{GLOW}" stroke-width="{w}"/>'
            f'<g transform="translate({c - 262 * s:.2f},{c - 263 * s:.2f}) scale({s:.4f})">{MARK}</g>')
SHADE = '<defs><radialGradient id="g" cx=".5" cy=".45" r=".6"><stop offset="0" stop-color="#14606a"/><stop offset=".6" stop-color="#0a2a30"/><stop offset="1" stop-color="#040c0e"/></radialGradient></defs>'
save("launcher.svg", 512, 512, SHADE + ringed(256, 252, 14, "url(#g)"))
# Android 8 and up: the launcher cuts the shape itself, out of the middle 72 of 108. The ring stays inside every shape.
save("launcher_front.svg", 432, 432, SHADE + ringed(216, 134, 8, "url(#g)"))
print("wordmark", W, "x", H)
