"""Genera docs/banner.png (1280x480). Uso: python3 docs/banner.py"""
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import os

W, H, S = 1280, 480, 2  # se dibuja al doble y se reduce para suavizar bordes
F = "/usr/share/fonts/truetype/dejavu/"
def font(size, bold=False, mono=False):
    name = "DejaVuSansMono" if mono else "DejaVuSans"
    return ImageFont.truetype(F + name + ("-Bold" if bold else "") + ".ttf", size * S)

img = Image.new("RGB", (W * S, H * S), "#0b0f17")
px = img.load()
for y in range(H * S):          # degradado vertical
    t = y / (H * S)
    row = (int(11 + 6 * t), int(15 + 5 * t), int(23 + 14 * t))
    for x in range(W * S):
        px[x, y] = row

glow = Image.new("RGBA", img.size, (0, 0, 0, 0))
g = ImageDraw.Draw(glow)
g.ellipse([-200 * S, -220 * S, 520 * S, 420 * S], fill=(94, 129, 255, 70))
g.ellipse([820 * S, 180 * S, 1400 * S, 700 * S], fill=(46, 204, 170, 46))
glow = glow.filter(ImageFilter.GaussianBlur(120 * S))
img = Image.alpha_composite(img.convert("RGBA"), glow)
d = ImageDraw.Draw(img)

def s(*v): return [x * S for x in v]

# --- izquierda: marca
d.ellipse(s(74, 92, 84, 102), fill="#7c9cff")
d.text((94 * S, 88 * S), "LAUNCHER ANDROID · TU TELÉFONO ES UN CHAT", font=font(13, True), fill="#9db4ff")
d.text((70 * S, 122 * S), "Dime", font=font(92, True), fill="#f2f5ff")
d.text((74 * S, 240 * S), "Pídelo con palabras. El modelo decide,", font=font(23), fill="#b9c2d8")
d.text((74 * S, 272 * S), "el teléfono ejecuta.", font=font(23), fill="#b9c2d8")
d.text((74 * S, 318 * S), "Java puro · sin layouts XML · 30 herramientas", font=font(15), fill="#7884a0")
x = 74
for chip in ["Nube: Claude", "Local: Gemma · Qwen", "Sin internet"]:
    w = d.textlength(chip, font=font(14)) / S + 30
    d.rounded_rectangle(s(x, 366, x + w, 400), radius=17 * S, fill="#161c2b", outline="#2c3650", width=S)
    d.text(((x + 15) * S, 374 * S), chip, font=font(14), fill="#aeb9d3")
    x += w + 10

# --- derecha: el producto, una conversación
cx, cy, cw, ch = 730, 54, 480, 372
d.rounded_rectangle(s(cx, cy, cx + cw, cy + ch), radius=26 * S, fill="#111624", outline="#283048", width=S)
d.text(((cx + 26) * S, (cy + 20) * S), "9:41", font=font(26, True), fill="#eef1fa")
d.text(((cx + 28) * S, (cy + 54) * S), "dom, 6 dic", font=font(12), fill="#7884a0")
d.line(s(cx + 20, cy + 82, cx + cw - 20, cy + 82), fill="#222a3f", width=S)

def bubble(text, y, me):
    f = font(15)
    w = d.textlength(text, font=f) / S + 30
    x0 = cx + cw - 24 - w if me else cx + 24
    d.rounded_rectangle(s(x0, y, x0 + w, y + 38), radius=19 * S, fill="#4f6fe8" if me else "#1c2336")
    d.text(((x0 + 15) * S, (y + 9) * S), text, font=f, fill="#ffffff" if me else "#d6dcee")

bubble("escríbele a Laura que ya voy", cy + 100, True)
d.text(((cx + 28) * S, (cy + 150) * S), "> buscar_contacto · enviar_whatsapp", font=font(11.5, mono=True), fill="#5fd0b4")
bubble("Listo, te lo dejé escrito; dale enviar.", cy + 174, False)
bubble("pon una alarma a las 6", cy + 226, True)
bubble("Hecho: alarma a las 6:00.", cy + 276, False)

d.rounded_rectangle(s(cx + 20, cy + ch - 50, cx + cw - 20, cy + ch - 14), radius=18 * S, fill="#0d111c", outline="#283048", width=S)
d.text(((cx + 38) * S, (cy + ch - 41) * S), "Dime…", font=font(14), fill="#5b6682")

out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "banner.png")
img.convert("RGB").resize((W, H), Image.LANCZOS).save(out, optimize=True)
print(out)
