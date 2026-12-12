# Generates the KAN-20 purple car launcher icon as SVG preview + Android vector drawables.
# Usage: python3 tools/icon/generate_launcher_icon.py app/src/main/res build/icon-preview
import os, sys
R = sys.argv[1]  # repo res dir
OUT = sys.argv[2]

def mx(d):
    """Mirror absolute path data horizontally around x=54 (viewport 108)."""
    import re
    out = []
    for cmd, args in re.findall(r'([A-Za-z])([^A-Za-z]*)', d):
        nums = [float(n) for n in re.findall(r'-?[\d.]+', args)]
        pairs = [f"{108 - nums[k]:g},{nums[k+1]:g}" for k in range(0, len(nums), 2)]
        out.append(cmd + ' '.join(pairs))
    return ' '.join(out)

PURPLE = '#8B3FD1'; PURPLE_LT = '#B276EE'; PURPLE_DK = '#5E2496'
GLASS = '#2A1846'; DARK = '#160C26'; WHITE = '#FFFFFF'; SILVER = '#DCCFF2'; AMBER = '#FFC83D'

tyreL = 'M31,66 L39,66 L39,75 Q39,77 37,77 L33,77 Q31,77 31,75 Z'
doorL = 'M40.5,50 L43,41.5 L36.5,30.5 Q35.2,28.6 33.2,29.4 L31.6,30.4 Q29.9,31.6 30.6,33.6 L36,48.5 Z'
doorInL = 'M40,48 L41.6,42.2 L36.2,33 Q35.4,31.9 34.4,32.4 L33.6,32.9 Q32.8,33.5 33.2,34.6 L37.5,46.6 Z'
stripeL = 'M32.4,32.6 L37.8,47.6 L38.6,47.3 L33.3,32.1 Z'
body = ('M29,70 L29,60.5 Q29,55.5 34,53.5 L40,50.5 L43,41.5 Q44,39.5 46,39.5 L62,39.5 Q64,39.5 65,41.5 '
        'L68,50.5 L74,53.5 Q79,55.5 79,60.5 L79,70 Q79,73 76,73 L32,73 Q29,73 29,70 Z')
hood = 'M40,50.5 L68,50.5 L73,53.6 L35,53.6 Z'
glass = 'M41.6,49.5 L44.4,42.2 Q45,41 46.4,41 L61.6,41 Q63,41 63.6,42.2 L66.4,49.5 Z'
shine = 'M47,48.5 L50.5,42 L53,42 L49.5,48.5 Z'
grille = 'M46.5,59 L61.5,59 Q63.6,59 63.2,61 L62,67.2 Q61.7,68.6 60.2,68.6 L47.8,68.6 Q46.3,68.6 46,67.2 L44.8,61 Q44.4,59 46.5,59 Z'
grilleIn = 'M47.2,60.4 L60.8,60.4 Q62,60.4 61.8,61.6 L60.8,66.6 Q60.6,67.3 59.8,67.3 L48.2,67.3 Q47.4,67.3 47.2,66.6 L46.2,61.6 Q46,60.4 47.2,60.4 Z'
lightL = 'M32.5,57 Q38,63.2 45.2,58.6 Q38.2,61 32.5,57 Z'
intakeL = 'M33,66.2 L42.5,66.2 L43.6,70 L33,70 Z'
sign = 'M49,35 L59,35 Q60,35 60,36 L60,39.5 L48,39.5 L48,36 Q48,35 49,35 Z'
shadow = 'M24,77 Q54,82 84,77 Q54,74 24,77 Z'

fg = [
    (shadow, '#000000', 0.18),
    (tyreL, DARK, 1), (mx(tyreL), DARK, 1),
    (doorL, PURPLE, 1), (mx(doorL), PURPLE, 1),
    (doorInL, PURPLE_DK, 1), (mx(doorInL), PURPLE_DK, 1),
    (stripeL, WHITE, 0.9), (mx(stripeL), WHITE, 0.9),
    (sign, AMBER, 1),
    (body, PURPLE, 1),
    (hood, PURPLE_LT, 1),
    (glass, GLASS, 1),
    (shine, WHITE, 0.35),
    (grille, SILVER, 1), (grilleIn, DARK, 1),
    (intakeL, DARK, 1), (mx(intakeL), DARK, 1),
    (lightL, WHITE, 1), (mx(lightL), WHITE, 1),
]
BG = '#F1E8FB'
bgpath = 'M0,0 L108,0 L108,108 L0,108 Z'

# Monochrome: one silhouette with the glass, grille and lights cut out (evenOdd).
mono = [
    (tyreL, WHITE, 1), (mx(tyreL), WHITE, 1),
    (doorL, WHITE, 1), (mx(doorL), WHITE, 1),
    (sign, WHITE, 1),
    (' '.join([body, glass, grille, lightL, mx(lightL), intakeL, mx(intakeL)]), WHITE, 1, 'evenOdd'),
]

def vd(paths, name):
    lines = ['<?xml version="1.0" encoding="utf-8"?>',
             f'<!-- KAN-20: original purple car launcher icon ({name}). Generated; 108x108 adaptive-icon viewport. -->',
             '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
             '    android:width="108dp"', '    android:height="108dp"',
             '    android:viewportWidth="108"', '    android:viewportHeight="108">']
    for p in paths:
        d, c, a = p[0], p[1], p[2]
        attrs = [f'android:fillColor="{c}"']
        if a != 1: attrs.append(f'android:fillAlpha="{a}"')
        if len(p) > 3: attrs.append(f'android:fillType="{p[3]}"')
        attrs.append(f'android:pathData="{d}"')
        lines.append('    <path\n        ' + '\n        '.join(attrs) + ' />')
    lines.append('</vector>')
    return '\n'.join(lines) + '\n'

def svg(paths, bg=None, mask='circle', size=432):
    body = ''.join(f'<path d="{p[0]}" fill="{p[1]}" fill-opacity="{p[2]}"' + (' fill-rule="evenodd"' if len(p) > 3 else '') + '/>' for p in paths)
    clip = {'circle': '<circle cx="54" cy="54" r="36"/>', 'squircle': '<rect x="18" y="18" width="72" height="72" rx="14"/>', 'none': '<rect width="108" height="108"/>'}[mask]
    vb = '18 18 72 72' if mask != 'none' else '0 0 108 108'
    b = f'<rect width="108" height="108" fill="{bg}"/>' if bg else ''
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="{vb}"><clipPath id="c">{clip}</clipPath><g clip-path="url(#c)">{b}{body}</g></svg>'

os.makedirs(f'{R}/drawable', exist_ok=True); os.makedirs(f'{R}/mipmap-anydpi-v26', exist_ok=True)
open(f'{R}/drawable/ic_launcher_foreground.xml', 'w').write(vd(fg, 'foreground'))
open(f'{R}/drawable/ic_launcher_monochrome.xml', 'w').write(vd(mono, 'monochrome, Android 13 themed icons'))
open(f'{R}/drawable/ic_launcher_background.xml', 'w').write(vd([(bgpath, BG, 1)], 'background'))
os.makedirs(OUT, exist_ok=True)
html = '<html><body style="margin:0;background:#fff;display:flex;gap:28px;padding:28px;align-items:center;font-family:sans-serif">'
for m in ['circle', 'squircle']:
    html += svg(fg, BG, m, 300)
html += svg(mono, '#3A2E4A', 'circle', 300).replace(f'fill="{WHITE}"', 'fill="#E6D9FF"')
html += '<div style="display:flex;flex-direction:column;gap:10px">' + svg(fg, BG, 'circle', 96) + svg(fg, BG, 'circle', 48) + '</div></body></html>'
open(f'{OUT}/preview.html', 'w').write(html)
