import math, os, struct, zlib

def png(path, size, pixel):
    # pixel(x, y) -> (r,g,b,a) in 0..255, x,y in float px coords
    SS = 3
    rows = bytearray()
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            ar = ag = ab = aa = 0.0
            for sy in range(SS):
                for sx in range(SS):
                    r, g, b, a = pixel(x + (sx + 0.5) / SS, y + (sy + 0.5) / SS)
                    ar += r * a; ag += g * a; ab += b * a; aa += a
            n = SS * SS
            if aa > 0:
                rr, gg, bb = ar / aa, ag / aa, ab / aa
            else:
                rr = gg = bb = 0
            A = aa / n
            row += bytes((int(max(0, min(255, rr))), int(max(0, min(255, gg))),
                          int(max(0, min(255, bb))), int(max(0, min(255, A * 255)))))
        rows += row
    def chunk(t, d):
        c = t + d
        return struct.pack('>I', len(d)) + c + struct.pack('>I', zlib.crc32(c) & 0xffffffff)
    data = (b'\x89PNG\r\n\x1a\n'
            + chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(bytes(rows), 9))
            + chunk(b'IEND', b''))
    open(path, 'wb').write(data)

def sdf_box(px, py, hw, hh):
    dx = abs(px) - hw
    dy = abs(py) - hh
    ox, oy = max(dx, 0.0), max(dy, 0.0)
    return math.hypot(ox, oy) + min(max(dx, dy), 0.0)

def make(size, transparent_bg=False, inset=0.0):
    S = float(size)
    cx = cy = S / 2.0
    ring = 0.355 * S * (1 - inset)
    ring_w = 0.019 * S * (1 - inset * 0.6)
    bw, bh = 0.195 * S * (1 - inset), 0.126 * S * (1 - inset)
    rect_w = 0.0175 * S * (1 - inset * 0.6)
    ang = math.radians(-16.0)
    ca, sa = math.cos(ang), math.sin(ang)

    def pixel(x, y):
        dx, dy = x - cx, y - cy
        # background: near-black with a very faint radial lift
        if transparent_bg:
            bg = (0, 0, 0, 0.0)
        else:
            d = math.hypot(dx, dy) / (S * 0.72)
            v = 0.055 - 0.030 * min(1.0, d)
            bg = (16 + 10 * v / 0.055, 16 + 11 * v / 0.055, 19 + 12 * v / 0.055, 1.0)
        r, g, b, a = bg

        # ring
        dr = abs(math.hypot(dx, dy) - ring)
        if dr < ring_w / 2:
            t = 1 - dr / (ring_w / 2)
            ca2 = min(1.0, t * 1.6) * 0.80
            r = r * (1 - ca2) + 255 * ca2
            g = g * (1 - ca2) + 255 * ca2
            b = b * (1 - ca2) + 253 * ca2
            a = a + (1 - a) * ca2

        # tilted frame
        lx = dx * ca - dy * sa
        ly = dx * sa + dy * ca
        df = abs(sdf_box(lx, ly, bw, bh))
        if df < rect_w / 2:
            t = 1 - df / (rect_w / 2)
            cf = min(1.0, t * 1.7) * 0.96
            r = r * (1 - cf) + 255 * cf
            g = g * (1 - cf) + 253 * cf
            b = b * (1 - cf) + 245 * cf
            a = a + (1 - a) * cf
        return (r, g, b, a)

    return pixel

specs = [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)]
base = os.path.join('app', 'res')
for dpi, sz in specs:
    folder = os.path.join(base, 'mipmap-' + dpi)
    os.makedirs(folder, exist_ok=True)
    png(os.path.join(folder, 'ic_launcher.png'), sz, make(sz))
    # adaptive foreground: content drawn inside the 66/108 safe zone
    png(os.path.join(folder, 'ic_fg.png'), sz, make(sz, transparent_bg=True, inset=0.20))
# preview at high res for inspection
png(os.path.join('app', 'icon_preview.png'), 512, make(512))
print('icons ok')
