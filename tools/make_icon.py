# One design, two outputs: an SVG preview and the Android adaptive-icon vector drawables (108 x 108 dp canvas,
# everything important inside the 66 dp safe circle in the middle).
import math, sys
NAVY, GREEN, BLUE, WHITE = "#15213B", "#4CC35E", "#0A84FF", "#FFFFFF"
cx, cy = 50.0, 50.0                      # the transmitter, a little up and left to leave room for the badge
arcs = [(9, 4.0), (16, 4.0), (23, 4.0)]   # radius, stroke

def pt(r, deg):
    a = math.radians(deg)
    return cx + r * math.cos(a), cy + r * math.sin(a)

def arc_path(r, a0, a1):
    x0, y0 = pt(r, a0); x1, y1 = pt(r, a1)
    return f"M{x0:.2f},{y0:.2f} A{r},{r} 0 0,1 {x1:.2f},{y1:.2f}"

wave_paths = []
for r, w in arcs:
    wave_paths.append((arc_path(r, 140, 220), w))   # left  (((
    wave_paths.append((arc_path(r, 320, 400), w))   # right )))
bx, by, br = 72.0, 72.0, 12.5                       # Bluetooth badge, bottom right, inside the safe zone
rune = f"M{bx-4},{by-3.5} L{bx+4},{by+3.5} L{bx},{by+7} L{bx},{by-7} L{bx+4},{by-3.5} L{bx-4},{by+3.5}"

def svg(size=432, round_mask=True):
    s = size / 108
    body = [f'<rect width="108" height="108" fill="{NAVY}"/>']
    for d, w in wave_paths:
        body.append(f'<path d="{d}" fill="none" stroke="{GREEN}" stroke-width="{w}" stroke-linecap="round"/>')
    body.append(f'<circle cx="{cx}" cy="{cy}" r="4.5" fill="{WHITE}"/>')
    body.append(f'<circle cx="{bx}" cy="{by}" r="{br + 2.5}" fill="{NAVY}"/>')
    body.append(f'<circle cx="{bx}" cy="{by}" r="{br}" fill="{BLUE}"/>')
    body.append(f'<path d="{rune}" fill="none" stroke="{WHITE}" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/>')
    clip = '<clipPath id="m"><circle cx="54" cy="54" r="40"/></clipPath>' if round_mask else ''
    g = f'<g clip-path="url(#m)">' if round_mask else '<g>'
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="0 0 108 108">'
            f'<defs>{clip}</defs>{g}{"".join(body)}</g></svg>')

def vectors(out):
    import os
    os.makedirs(f"{out}/drawable", exist_ok=True); os.makedirs(f"{out}/mipmap-anydpi-v26", exist_ok=True)
    hdr = ('<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
           '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n')
    open(f"{out}/drawable/ic_launcher_background.xml", "w").write(
        hdr + f'    <path android:fillColor="{NAVY}" android:pathData="M0,0h108v108h-108z"/>\n</vector>\n')
    def circle(x, y, r): return f"M{x - r},{y} a{r},{r} 0 1,0 {2*r},0 a{r},{r} 0 1,0 {-2*r},0"
    def fg(mono):
        g = WHITE if mono else GREEN; b = WHITE if mono else BLUE; n = "#000000" if mono else NAVY
        p = []
        for d, w in wave_paths:
            p.append(f'    <path android:strokeColor="{g}" android:strokeWidth="{w}" android:strokeLineCap="round" android:pathData="{d}"/>')
        p.append(f'    <path android:fillColor="{WHITE}" android:pathData="{circle(cx, cy, 4.5)}"/>')
        if not mono:
            p.append(f'    <path android:fillColor="{n}" android:pathData="{circle(bx, by, br + 2.5)}"/>')
            p.append(f'    <path android:fillColor="{b}" android:pathData="{circle(bx, by, br)}"/>')
            p.append(f'    <path android:strokeColor="{WHITE}" android:strokeWidth="2.2" android:strokeLineCap="round" android:strokeLineJoin="round" android:pathData="{rune}"/>')
        else:   # themed icons: one colour, so the badge is a ring with the rune
            p.append(f'    <path android:strokeColor="{WHITE}" android:strokeWidth="2.2" android:pathData="{circle(bx, by, br - 1.1)}"/>')
            p.append(f'    <path android:strokeColor="{WHITE}" android:strokeWidth="2.2" android:strokeLineCap="round" android:strokeLineJoin="round" android:pathData="{rune}"/>')
        return hdr + "\n".join(p) + "\n</vector>\n"
    open(f"{out}/drawable/ic_launcher_foreground.xml", "w").write(fg(False))
    open(f"{out}/drawable/ic_launcher_monochrome.xml", "w").write(fg(True))
    adaptive = ('<?xml version="1.0" encoding="utf-8"?>\n'
                '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
                '    <background android:drawable="@drawable/ic_launcher_background"/>\n'
                '    <foreground android:drawable="@drawable/ic_launcher_foreground"/>\n'
                '    <monochrome android:drawable="@drawable/ic_launcher_monochrome"/>\n'
                '</adaptive-icon>\n')
    open(f"{out}/mipmap-anydpi-v26/ic_launcher.xml", "w").write(adaptive)
    open(f"{out}/mipmap-anydpi-v26/ic_launcher_round.xml", "w").write(adaptive)

if __name__ == "__main__":
    import cairosvg
    cairosvg.svg2png(bytestring=svg(432, True).encode(), write_to="preview_round.png")
    cairosvg.svg2png(bytestring=svg(432, False).encode(), write_to="preview_square.png")
    # how it looks small, as on a home screen
    cairosvg.svg2png(bytestring=svg(432, True).encode(), write_to="preview_small.png", output_width=96, output_height=96)
    vectors(sys.argv[1])
