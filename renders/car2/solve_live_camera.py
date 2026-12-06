"""Kamera dla renderu na zywo: auto ma stac dokladnie tam, gdzie w projekcie.

    blender -b -P renders/car2/solve_live_camera.py

Canvas = cala karta ekranu Auto (1114x552 w przestrzeni projektowej), nie
wycinek - wtedy jedyna krawedzia jest krawedz karty, a tam przyciecie auta
i cienia wyglada naturalnie, jak okno.

1. Z kanalu alfa res/drawable-nodpi/e60_34.png bierze polozenie auta w
   projekcie (lewy brzeg, dach, spod) i przelicza je na wspolrzedne karty.
2. Uniesienie 11.5 st. jak w starym renderze, odleglosc 9 m (stary model mial
   ok. 2.9 m dlugosci, wiec jego 5.4 m to ok. 9 m od auta w pelnym rozmiarze).
3. KAT patrzenia dobiera bisekcja - tak, zeby tyl auta wypadl tam, gdzie
   w projekcie. To kat decyduje o dlugosci auta wzgledem wysokosci; odleglosc
   prawie nie (sprawdzone krzywa: 5 m -> 1.091, 16 m -> 1.114, cel 1.044).
   Pierwsza wersja wziela kat 36.7 st. ze starego renderu i auto wyszlo za
   dlugie - karta ucinala je przy slupku B. Tamten kat byl liczony wzgledem
   srodka ukladu starego modelu, nie wzgledem auta.
4. Dla kazdego kata dobiera ogniskowa (FOV) i przesuniecie sensora tak,
   zeby przod, dach i spod trafily w polozenie z punktu 1.
Wypisuje stale do CarScene.kt.
"""
import bpy
import os
import sys
import math
import numpy as np
from mathutils import Vector
from bpy_extras.object_utils import world_to_camera_view

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import assemble   # noqa: E402

PNG = os.path.normpath(os.path.join(HERE, "..", "..", "launcher", "app", "src", "main",
                                    "res", "drawable-nodpi", "e60_34.png"))
# uklad z AutoAndApps.kt (przestrzen projektowa 1920x720)
CARD = (24.0, 24.0, 1114.0, 552.0)       # x, y, szer., wys.
BOX = (614.0, 89.5, 592.0, 373.0)        # obrazek auta, celowo wystaje poza karte

ANGLE = 36.7          # st., punkt startowy; wlasciwy kat dobiera bisekcja
ELEV = 11.5           # st. nad celem
# Odleglosc w poziomie. Stary model mial ok. 2.9 m (skala ~0.6), wiec jego
# 5.4 m odpowiada ok. 9 m od auta w pelnym rozmiarze. Na dlugosc auta w kadrze
# odleglosc prawie nie wplywa, ale na charakter perspektywy - tak.
DIST = 9.0
TARGET = Vector((0.0, 0.05, 0.62))
CW, CH = 1114, 552    # proporcje canvasu = karta


def png_bbox(path, thr=0.5):
    img = bpy.data.images.load(path)
    w, h = img.size
    a = np.array(img.pixels[:], dtype=np.float32).reshape(h, w, 4)[:, :, 3]
    ys, xs = np.where(a > thr)
    # piksele Blendera sa od dolu: wiersz 0 = dol obrazka
    left, right = xs.min() / (w - 1), xs.max() / (w - 1)
    bottom_up, top_up = ys.min() / (h - 1), ys.max() / (h - 1)
    return left, right, 1.0 - top_up, 1.0 - bottom_up   # top/bottom liczone od GORY


def to_card(lx, ty, by):
    cx, cy, cw, ch = CARD
    bx, by0, bw, bh = BOX
    left = (bx + lx * bw - cx) / cw
    top = 1.0 - (by0 + ty * bh - cy) / ch          # od dolu, jak w world_to_camera_view
    bottom = 1.0 - (by0 + by * bh - cy) / ch
    return left, top, bottom


def main():
    L, R, T, B = png_bbox(PNG)
    tl, tt, tb = to_card(L, T, B)
    print("SOLVE_START")
    print("e60_34.png: lewo=%.3f prawo=%.3f gora=%.3f dol=%.3f (od gory)" % (L, R, T, B))
    print("cel na karcie: przod=%.3f dach=%.3f spod=%.3f (y od dolu)" % (tl, tt, tb))

    res = assemble.build({"interior": False})
    sc = bpy.context.scene
    sc.render.resolution_x, sc.render.resolution_y = CW, CH

    pts = []
    meshes = [o for o in bpy.data.objects if o.type == "MESH" and not o.hide_render]
    total = sum(len(o.data.vertices) for o in meshes)
    stride = max(1, total // 25000)
    for o in meshes:
        n = len(o.data.vertices)
        co = np.empty(n * 3, dtype=np.float32)
        o.data.vertices.foreach_get("co", co)
        co = co.reshape(n, 3)[::stride]
        m = np.array(o.matrix_world, dtype=np.float32)
        hom = np.hstack([co, np.ones((len(co), 1), dtype=np.float32)])
        pts.extend(Vector(p) for p in (hom @ m.T)[:, :3])

    cd = bpy.data.cameras.new("live")
    cam = bpy.data.objects.new("live", cd)
    sc.collection.objects.link(cam)
    sc.camera = cam
    cd.sensor_fit = "HORIZONTAL"
    cd.sensor_width = 36.0
    a = math.radians(ANGLE)
    cam.location = Vector((DIST * math.sin(a), -DIST * math.cos(a),
                           TARGET.z + DIST * math.tan(math.radians(ELEV))))
    d = TARGET - cam.location
    cam.rotation_euler = d.to_track_quat("-Z", "Y").to_euler()

    def bbox():
        bpy.context.view_layer.update()
        xs, ys = [], []
        for p in pts:
            c = world_to_camera_view(sc, cam, p)
            xs.append(c.x)
            ys.append(c.y)
        return min(xs), max(xs), min(ys), max(ys)

    angle_now = [ANGLE]

    def place(dist):
        a = math.radians(angle_now[0])
        cam.location = Vector((dist * math.sin(a), -dist * math.cos(a),
                               TARGET.z + dist * math.tan(math.radians(ELEV))))
        d = TARGET - cam.location
        cam.rotation_euler = d.to_track_quat("-Z", "Y").to_euler()

    def fit(dist):
        """Dla danej odleglosci dobiera ogniskowa i przesuniecie pod przod, dach i spod."""
        place(dist)
        cd.lens = 30.0
        cd.shift_x = cd.shift_y = 0.0
        for _ in range(8):
            l, r, b, t = bbox()
            cd.lens *= (tt - tb) / (t - b)          # wysokosc auta ~ ogniskowa
            l, r, b, t = bbox()
            cd.shift_x += l - tl                     # x' = x - shift_x
            cd.shift_y -= (tt - t) * (CH / float(CW))  # y' = y - shift_y * W/H
        return bbox()

    # Dlugosc auta wzgledem wysokosci zalezy od KATA patrzenia (im bardziej od
    # przodu, tym krotsze auto), a prawie nie od odleglosci - sprawdzone krzywa:
    # 5 m -> 1.091, 16 m -> 1.114, cel 1.044 poza zasiegiem. Dlatego bisekcja
    # idzie po kacie, przy stalej odleglosci. Najpierw krzywa, zeby widziec,
    # ze zaleznosc jest monotoniczna i cel jest w zasiegu.
    tr = (BOX[0] + R * BOX[2] - CARD[0]) / CARD[2]
    print("cel tylu na karcie: %.3f (prawy brzeg auta z e60_34.png)" % tr)
    print("krzywa: kat -> tyl (odleglosc %.1f m)" % DIST)
    curve = []
    for aa in (12.0, 18.0, 24.0, 30.0, 36.7, 42.0):
        angle_now[0] = aa
        r = fit(DIST)[1]
        curve.append((aa, r))
        print("  %5.1f st -> tyl=%.3f  (ogniskowa %.1f mm)" % (aa, r, cd.lens))
    rs = [c[1] for c in curve]
    if not (min(rs) <= tr <= max(rs)):
        print("CEL POZA ZASIEGIEM - nie zgaduje, sprawdz zalozenia")
        print("SOLVE_END")
        return
    lo, hi = 12.0, 42.0
    angle_now[0] = lo
    r_lo = fit(DIST)[1]
    for _ in range(16):
        mid = 0.5 * (lo + hi)
        angle_now[0] = mid
        r_mid = fit(DIST)[1]
        if (r_mid - tr) * (r_lo - tr) > 0:
            lo, r_lo = mid, r_mid
        else:
            hi = mid
    angle_now[0] = 0.5 * (lo + hi)
    dist = DIST
    l, r, b, t = fit(dist)

    fov_x = 2.0 * math.degrees(math.atan(18.0 / cd.lens))
    e = cam.location
    print("WYNIK")
    print("  przod=%.3f tyl=%.3f (>1 = poza karta)  spod=%.3f dach=%.3f" % (l, r, b, t))
    print("  FOV_X_DEG = %.4f" % fov_x)
    print("  SHIFT_X = %.5f   SHIFT_Y = %.5f   (jednostki Blendera: ulamek szerokosci)"
          % (cd.shift_x, cd.shift_y))
    # Blender (x, y, z) -> glTF (x, z, -y)
    print("  EYE_GLTF = (%.4f, %.4f, %.4f)" % (e.x, e.z, -e.y))
    print("  TARGET_GLTF = (%.4f, %.4f, %.4f)" % (TARGET.x, TARGET.z, -TARGET.y))
    print("  ANGLE=%.2f ELEV=%.1f DIST=%.3f" % (angle_now[0], ELEV, dist))
    print("SOLVE_END")


if __name__ == "__main__":
    main()
