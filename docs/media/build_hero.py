"""Draws the README's animated header in light and dark: python3 docs/media/build_hero.py

GitHub shows an SVG inside <img> with its own CSS animations and no scripts or external files, so the
whole header is one SVG per theme: system fonts, one stepped CSS animation for the receipt (a thermal
printer feeds paper in steps), and the final frame under reduced motion.
"""
import os
import xml.dom.minidom

HERE = os.path.dirname(os.path.abspath(__file__))

THEMES = {
    "light": dict(bg="#f5f5f7", ink="#1d1d1f", ink2="#6e6e73", blue="#0071e3", body="#ffffff", edge="#d2d2d7", chip="#ffffff", slot="#1d1d1f", green="#1d8a3a", on_green="#ffffff"),
    "dark": dict(bg="#000000", ink="#f5f5f7", ink2="#86868b", blue="#2997ff", body="#1d1d1f", edge="#424245", chip="#1d1d1f", slot="#000000", green="#30d158", on_green="#000000"),
}

SANS = "-apple-system,BlinkMacSystemFont,'SF Pro Display','Segoe UI',Helvetica,Arial,sans-serif"
MONO = "ui-monospace,'SF Mono',Menlo,Consolas,'Liberation Mono',monospace"

RECEIPT = [
    ("word", "TILLWRIGHT"),
    ("center", "Demo store · Bill 0015"),
    ("rule", ""),
    ("row", "1 × Matcha Latte", "220.00"),
    ("row", "1 × Caramel Frappé", "240.00"),
    ("row", "1 × Hazelnut Latte", "190.00"),
    ("reward", "Reward · 100 points", "−100.00"),
    ("rule", ""),
    ("bold", "TOTAL", "₹550.00"),
    ("row", "Paid via UPI ✓", "550.00"),
    ("rule", ""),
    ("center", "LOYALTY POINTS"),
    ("row", "46 + 65 − 100", "= 11"),
]

CHIPS = ["Kotlin · Compose", "Odoo 19", "Card · UPI · Cash", "Loyalty points"]


def receipt(c, x, top, w):
    out, y = [], top + 30
    for kind, *t in RECEIPT:
        if kind == "word":
            out.append(f'<text x="{x + w / 2}" y="{y}" text-anchor="middle" class="r w">{t[0]}</text>')
            y += 22
        elif kind == "center":
            out.append(f'<text x="{x + w / 2}" y="{y}" text-anchor="middle" class="r">{t[0]}</text>')
            y += 18
        elif kind == "rule":
            out.append(f'<line x1="{x + 14}" x2="{x + w - 14}" y1="{y - 6}" y2="{y - 6}" class="rule"/>')
            y += 10
        else:
            cls = {"row": "r", "bold": "r b", "reward": "r g"}[kind]
            out.append(f'<text x="{x + 14}" y="{y}" class="{cls}">{t[0]}</text>')
            out.append(f'<text x="{x + w - 14}" y="{y}" text-anchor="end" class="{cls}">{t[1]}</text>')
            y += 18
    return "\n    ".join(out), y - top + 8


def chips(c, x, y):
    out = []
    for label in CHIPS:
        w = round(len(label) * 7.9 + 28)
        out.append(f'<rect x="{x}" y="{y}" width="{w}" height="30" rx="15" class="chip"/>')
        out.append(f'<text x="{x + w / 2}" y="{y + 20}" text-anchor="middle" class="chipt">{label}</text>')
        x += w + 10
    return "\n  ".join(out)


def svg(theme):
    c = THEMES[theme]
    W, H = 1200, 500
    px, pw = 812, 260  # the paper
    slot_y = 392  # where the paper leaves the printer
    body, height = receipt(c, px, 0, pw)
    rise = height + 6  # paper starts fully inside the printer
    top = slot_y - height
    cycle = 10  # seconds
    return f"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" width="{W}" height="{H}" role="img" aria-labelledby="t d">
<title id="t">Tillwright: a till built never to lose a payment</title>
<desc id="d">A receipt prints from a till: Matcha Latte, Caramel Frappé and Hazelnut Latte, a 100-point loyalty reward, ₹550 paid by UPI, and the customer's points after the bill.</desc>
<style>
  .eyebrow {{ font: 600 15px {SANS}; letter-spacing: 0.14em; fill: {c['blue']}; }}
  .h1 {{ font: 700 56px {SANS}; letter-spacing: -0.02em; fill: {c['ink']}; }}
  .sub {{ font: 400 20px {SANS}; fill: {c['ink2']}; }}
  .chip {{ fill: {c['chip']}; stroke: {c['edge']}; }}
  .chipt {{ font: 500 14px {SANS}; fill: {c['ink']}; }}
  .r {{ font: 500 12.5px {MONO}; fill: #1d1d1f; }}
  .r.w {{ font: 800 19px {SANS}; letter-spacing: 0.12em; }}
  .r.b {{ font-weight: 800; font-size: 14px; }}
  .r.g {{ fill: #1d8a3a; }}
  .rule {{ stroke: #1d1d1f; stroke-dasharray: 3 3; opacity: 0.5; }}
  .feed {{ animation: feed {cycle}s steps(36, end) infinite; }}
  .led {{ animation: led {cycle}s linear infinite; }}
  .paid {{ animation: paid {cycle}s ease-out infinite; transform-box: fill-box; transform-origin: center; }}
  @keyframes feed {{
    0% {{ transform: translateY({rise}px); opacity: 1; }}
    34% {{ transform: translateY(0); opacity: 1; }}
    88% {{ transform: translateY(0); opacity: 1; }}
    96%, 100% {{ transform: translateY(0); opacity: 0; }}
  }}
  @keyframes led {{
    0%, 33% {{ fill: {c['blue']}; }}
    34%, 100% {{ fill: {c['green']}; }}
  }}
  @keyframes paid {{
    0%, 36% {{ opacity: 0; transform: scale(0.8); }}
    40%, 88% {{ opacity: 1; transform: scale(1); }}
    96%, 100% {{ opacity: 0; transform: scale(1); }}
  }}
  @media (prefers-reduced-motion: reduce) {{
    .feed, .led, .paid {{ animation: none; }}
  }}
</style>
<defs>
  <clipPath id="above"><rect x="0" y="0" width="{W}" height="{slot_y}"/></clipPath>
  <filter id="lift" x="-20%" y="-20%" width="140%" height="140%"><feDropShadow dx="0" dy="10" stdDeviation="14" flood-color="#000" flood-opacity="0.18"/></filter>
</defs>
<rect width="{W}" height="{H}" fill="{c['bg']}"/>
<text x="72" y="140" class="eyebrow">TILLWRIGHT</text>
<text x="72" y="206" class="h1">Built never to</text>
<text x="72" y="270" class="h1">lose a payment.</text>
<text x="72" y="320" class="sub">A native Android point of sale for card terminals.</text>
<text x="72" y="350" class="sub">Odoo keeps the books, the stock and the loyalty points.</text>
<g>
  {chips(c, 72, 386)}
</g>
<g clip-path="url(#above)">
  <g class="feed">
    <rect x="{px}" y="{top}" width="{pw}" height="{height}" rx="3" fill="#fbfbfd" filter="url(#lift)"/>
    <g transform="translate(0 {top})">
    {body}
    </g>
  </g>
</g>
<rect x="752" y="{slot_y - 8}" width="380" height="86" rx="22" fill="{c['body']}" stroke="{c['edge']}"/>
<rect x="{px - 6}" y="{slot_y - 3}" width="{pw + 12}" height="6" rx="3" fill="{c['slot']}"/>
<circle class="led" cx="1100" cy="{slot_y + 38}" r="5" fill="{c['green']}"/>
<g class="paid">
  <rect x="772" y="{slot_y + 20}" width="112" height="36" rx="18" fill="{c['green']}"/>
  <text x="828" y="{slot_y + 44}" text-anchor="middle" style="font: 700 15px {SANS}; fill: {c['on_green']};">✓ Paid</text>
</g>
</svg>
"""


for name in THEMES:
    text = svg(name)
    xml.dom.minidom.parseString(text.encode())  # a malformed SVG shows as a broken image on GitHub
    with open(os.path.join(HERE, f"hero-{name}.svg"), "w") as f:
        f.write(text)
    print(name, len(text.encode()), "bytes")
