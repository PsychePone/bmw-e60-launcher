"""Eksport przednich foteli z renders/car2 do launcher/app/src/main/assets/seat/seats.glb.

    blender -b --factory-startup -P renders/car2/export_seat.py

Ten sam model co auto (jedno zrodlo, assemble.py). Dwa wezly: `fotel_kierowca`
(bmw60_seat_FL) i `fotel_pasazer` (bmw60_seat_FR), kazdy wysrodkowany w X/Y
i postawiony na z=0 - launcher pokazuje jeden z nich.

Materialy (nazwy czyta launcher, SeatScene.kt):
  skora               - obicie (bmw60_interior)
  plastik             - podstawa, lamowki, drobne czesci (sunburst, red4)
  grzanie_siedzisko   - srodkowa wstawka siedziska  } bmw60_interior2, podzielone
  grzanie_oparcie     - srodkowa wstawka oparcia    } po kawalkach siatki (CUSHION_MAX_Y)
Grzanie launcher pokazuje, zmieniajac emisje i kolor tych dwoch materialow.
"""
import os
import sys

import bmesh
import bpy
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import assemble  # noqa: E402

OUT = os.path.join(HERE, "..", "..", "launcher", "app", "src", "main", "assets", "seat", "seats.glb")
SEATS = {"fotel_kierowca": "bmw60_seat_FL", "fotel_pasazer": "bmw60_seat_FR"}
# Wstawki to osobne kawalki siatki (14: siedzisko z przednia krawedzia, dolna
# i gorna czesc oparcia, drobiazgi). Kawalek nalezy do siedziska, gdy jego
# srodek lezy przed ta linia (Y auta, przod = minus): siedzisko ma srednio
# y < 0.0, oparcie > 0.2. Podzial po normalnej sciany mylil sie na pochylych
# pasach siedziska i poziomej listwie oparcia.
CUSHION_MAX_Y = 0.10

# kolory liniowe; ciemna skora jak na dotychczasowym renderze fotela
LOOK = {
    "skora": dict(color=(0.030, 0.028, 0.026), rough=0.45),
    "plastik": dict(color=(0.010, 0.010, 0.010), rough=0.55),
    "grzanie_siedzisko": dict(color=(0.030, 0.028, 0.026), rough=0.45),
    "grzanie_oparcie": dict(color=(0.030, 0.028, 0.026), rough=0.45),
}
MAP = {"bmw60_interior": "skora", "sunburst": "plastik", "red4": "plastik"}


def material(name, look=None):
    """Material o nazwie `name`; wyglad z LOOK[look or name]."""
    m = bpy.data.materials.get(name)
    if m:
        return m
    lk = LOOK[look or name]
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = (*lk["color"], 1.0)
    b.inputs["Roughness"].default_value = lk["rough"]
    b.inputs["Metallic"].default_value = 0.0
    return m


def assign_seat_materials(o, prefix="", split_y=CUSHION_MAX_Y):
    """Nadaje fotelowi materialy skora / plastik / grzanie_*. Wspolrzedne siatki
    musza byc w ukladzie, w ktorym `split_y` oddziela siedzisko od oparcia.
    `prefix` rozroznia fotele w jednej scenie (kabina: kierowca_ / pasazer_)."""
    me = o.data
    old = [m.name if m else "" for m in me.materials]
    base = ["skora", "plastik", "grzanie_siedzisko", "grzanie_oparcie"]
    names = [b if b in ("skora", "plastik") else prefix + b for b in base]
    # Indeksy czytamy PRZED wymiana materialow - materials.clear() zeruje je w siatce.
    bm = bmesh.new()
    bm.from_mesh(me)
    insert = old.index("bmw60_interior2")
    heat = {}                               # sciana wstawki -> material grzania (po kawalkach)
    pending = {f for f in bm.faces if f.material_index == insert}
    while pending:
        stack = [pending.pop()]
        isl = []
        while stack:
            g = stack.pop()
            isl.append(g)
            for e in g.edges:
                for h in e.link_faces:
                    if h in pending:
                        pending.discard(h)
                        stack.append(h)
        mean_y = sum(f.calc_center_median().y for f in isl) / len(isl)
        n = 2 if mean_y < split_y else 3
        for f in isl:
            heat[f] = n
    counts = dict.fromkeys(names, 0)
    for f in bm.faces:
        src_name = old[f.material_index] if f.material_index < len(old) else ""
        i = heat[f] if f in heat else base.index(MAP.get(src_name, "plastik"))
        f.material_index = i
        counts[names[i]] += 1
    me.materials.clear()
    for n, b in zip(names, base):
        me.materials.append(material(n, b))
    bm.to_mesh(me)
    bm.free()
    return counts


def make_seat(node_name, src):
    o = src.copy()
    o.data = src.data.copy()
    o.name = node_name
    bpy.context.scene.collection.objects.link(o)
    o.hide_render = False
    o.hide_set(False)

    # wspolrzedne w przestrzeni auta -> srodek X/Y w zerze, spod na z=0
    me = o.data
    me.transform(o.matrix_world)
    o.matrix_world.identity()
    vs = [v.co for v in me.vertices]
    mn = Vector([min(v[i] for v in vs) for i in range(3)])
    mx = Vector([max(v[i] for v in vs) for i in range(3)])
    shift = Vector(((mn.x + mx.x) / -2, (mn.y + mx.y) / -2, -mn.z))
    me.transform(__import__("mathutils").Matrix.Translation(shift))
    counts = assign_seat_materials(o, "", CUSHION_MAX_Y + shift.y)   # ta sama linia po przesunieciu
    print(node_name, "scian:", counts, "wymiary:", tuple(round(v, 3) for v in (mx - mn)))
    return o


def main():
    objs = assemble.load()
    assemble.place(objs)
    seats = [make_seat(n, objs[s]) for n, s in SEATS.items()]
    for o in bpy.context.scene.objects:
        o.select_set(o in seats)
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    bpy.ops.export_scene.gltf(
        filepath=OUT,
        export_format="GLB",
        use_selection=True,
        export_apply=True,
        export_yup=True,
        export_cameras=False,
        export_lights=False,
        export_animations=False,
        export_draco_mesh_compression_enable=True,
    )
    print("GLB %s  %.2f MB" % (os.path.abspath(OUT), os.path.getsize(OUT) / 1048576.0))
    print("EXPORT_DONE")


if __name__ == "__main__":
    main()
