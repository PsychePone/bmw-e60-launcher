"""Skladanie E60 z renders/car2 (jedyne zrodlo modelu).

GLB to katalog czesci z BeamNG: czesc obiektow stoi na swoim miejscu,
warianty sa poodsuwane w X/Z. Ten modul sklada wybrana konfiguracje
i dorabia opony, ktorych w modelu nie ma.

Uzycie:
    import assemble
    assemble.build()                       # seryjne 530i przedlift
    assemble.build({"wheels": "AMG_wheels", "tinted": True})

Zasada: wariant, ktory ma rodzenstwo stojace na miejscu, wyrownujemy
do niego (ANCHOR). Dla reszty jest jawny docelowy srodek Z (TARGET_Z).
"""
import bpy
import os
import math
from mathutils import Vector, Matrix

GLB = os.path.join(os.path.dirname(os.path.abspath(__file__)),
                   "source", "BMW 5 Series E60 2004-2010.glb")

# --- konfiguracja seryjnego 530i przedlift -------------------------------
STOCK_530I = {
    "bumper_F": "bmw60_bumper_F_b_stock",
    "bumper_R": "bmw60_bumper_R_a_stock",
    "fenders": "pref",                 # pref = przedlift (sprzed 03/2007)
    "tailgate": "bmw60_tailgate_sedan_pref",
    "wheels": "AMK_wheels",
    "lettering": "bmw60_lettering_tailgate_530i",
    "tinted": False,
    "sport_brakes": False,
    "steer": "bmw60_steer_stock",
    "interior": True,
    "chassis": False,                  # zawieszenie i naped - niewidoczne z zewnatrz
    # Obnizenie budy (m). W modelu nadkola stoja 7,5-8,5 cm nad opona - auto wygladalo
    # „jak traktor" (autor, 18.11.2026). Kola, tarcze, zaciski i piasty zostaja na miejscu.
    "drop": 0.04,
}

# Czesci, ktore jada z kolem, a nie z buda - przy obnizaniu zostaja.
WHEEL_PARTS = ("bmw60_brakedisc", "bmw60_caliper", "bmw60_hub", "rim_", "tire_", "AM")

# Os kola lezy na z=0.327, auto ma stac na z=0, wiec promien opony = 0.327.
AXLE_Z = 0.327
TIRE_R = 0.327
TIRE_WIDTH = 0.235

# Pozycje kol z tarcz hamulcowych - one stoja w narozlikach poprawnie.
WHEEL_POS = [
    (0.752, -1.359),    # FL
    (-0.752, -1.359),   # FR
    (0.778, 1.422),     # RL
    (-0.778, 1.422),    # RR
]

# --- jak dziala skladanie -------------------------------------------------
# Konwersja do GLB NIE ruszyla geometrii. Siatki wszystkich czesci sa w jednej,
# wspolnej przestrzeni auta, a warianty zostaly rozsuniete offsetem na poziomie
# OBIEKTU - samo `location`, przy zerowej rotacji i skali 1.0. Czesci stojace na
# miejscu (nadwozie, drzwi, blotniki _pref, klapa, szyba RR) maja location=(0,0,0),
# a odsuniete np.:
#     bmw60_bumper_F_b_stock    location = ( 1.893, 0.006, -1.764)
#     bmw60_hood                location = ( 0.000, 0.000, -1.130)
#     bmw60_doorglass_RL_sedan  location = ( 0.000, 0.000,  1.339)
# Dlatego cale skladanie to wyzerowanie `location` na kazdym obiekcie.
# Zadnych recznie dobieranych wysokosci - po wyzerowaniu czesci same trafiaja
# na swoje miejsca, bo tam je zamodelowano.


def bbox(o):
    cs = [o.matrix_world @ Vector(c) for c in o.bound_box]
    mn = Vector((min(c.x for c in cs), min(c.y for c in cs), min(c.z for c in cs)))
    mx = Vector((max(c.x for c in cs), max(c.y for c in cs), max(c.z for c in cs)))
    return mn, mx, (mn + mx) / 2


def load():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=GLB)
    return {o.name: o for o in bpy.data.objects if o.type == 'MESH'}


# Prog odrozniajacy siatke zamodelowana w przestrzeni auta od zamodelowanej
# wokol wlasnego origin. Panele nadwozia maja srodek siatki oddalony o 1.5-2.5 m,
# drobne czesci wnetrza ponizej 0.1 m.
VEHICLE_SPACE_MIN = 0.60


def local_center(o):
    """Srodek bboxa siatki w jej wlasnym ukladzie (bez transformacji obiektu)."""
    cs = [Vector(c) for c in o.bound_box]
    mn = Vector((min(c.x for c in cs), min(c.y for c in cs), min(c.z for c in cs)))
    mx = Vector((max(c.x for c in cs), max(c.y for c in cs), max(c.z for c in cs)))
    return (mn + mx) / 2


def place(objs):
    """Zeruje offsety parkowania - patrz komentarz na gorze pliku.

    Zerujemy TYLKO czesci zamodelowane w przestrzeni auta. Drobiazgi wnetrza
    (kierownica, pedaly, wskazowki, dzwignia kierunkowskazow) sa zamodelowane
    wokol wlasnego origin i ich `location` to faktyczne ustawienie w aucie -
    wyzerowanie zrzuciloby je na srodek ukladu.
    """
    moved, kept = [], []
    for name, o in objs.items():
        if o.location.length <= 1e-6:
            continue
        if local_center(o).length > VEHICLE_SPACE_MIN:
            moved.append((name, tuple(round(v, 3) for v in o.location)))
            o.location = Vector((0.0, 0.0, 0.0))
        else:
            kept.append(name)
    bpy.context.view_layer.update()
    return {"moved": moved, "kept": kept}


def make_tire(name, x, y, z, rim_outer_r=0.250):
    """Opona jako torus splaszczony do szerokosci biezika. W GLB opon nie ma."""
    major = (TIRE_R + rim_outer_r) / 2.0
    minor = (TIRE_R - rim_outer_r) / 2.0
    before = set(bpy.data.objects)
    bpy.ops.mesh.primitive_torus_add(major_radius=major, minor_radius=minor,
                                     major_segments=64, minor_segments=12,
                                     location=(x, y, z),
                                     rotation=(0, math.pi / 2, 0))
    # nie polegamy na bpy.context.object - bierzemy roznice zbiorow
    t = (set(bpy.data.objects) - before).pop()
    t.name = name
    # Os symetrii torusa to jego LOKALNY Z (po obrocie lezy wzdluz X swiata).
    # Skalujemy dane siatki, zeby nie zalezec od zaznaczenia w transform_apply.
    t.data.transform(Matrix.Diagonal((1.0, 1.0, TIRE_WIDTH / (2 * minor), 1.0)))
    for p in t.data.polygons:
        p.use_smooth = True
    return t


def mount_wheels(objs, rim_name):
    """Powiela felge na 4 naroznia i dokłada opony. W GLB jest jedna felga w origin."""
    rim = objs.get(rim_name)
    if not rim:
        return []
    made = []
    for i, (x, y) in enumerate(WHEEL_POS):
        r = rim.copy()
        r.data = rim.data.copy()
        bpy.context.scene.collection.objects.link(r)
        r.name = "rim_%d" % i
        if x < 0:
            r.scale.x *= -1     # prawa strona: lustro, zeby szprychy szly na zewnatrz
        # Lustro odbija wzgledem origin obiektu, a felga nie jest w nim wysrodkowana,
        # wiec pozycje liczymy PO odbiciu, inaczej prawe kola uciekaja o ~17 mm.
        bpy.context.view_layer.update()
        rc = bbox(r)[2]
        r.location += Vector((x - rc.x, y - rc.y, AXLE_Z - rc.z))
        made.append(r)
        made.append(make_tire("tire_%d" % i, x, y, AXLE_Z))
    rim.hide_render = True
    return made


def visible_set(cfg, objs):
    """Obiekty widoczne w wybranej konfiguracji."""
    suf = "_pref" if cfg["fenders"] == "pref" else ""
    keep = [
        "bmw60_body_sedan", "bmw60_hood",
        "bmw60_fender_L" + suf, "bmw60_fender_R" + suf,
        "bmw60_door_FL", "bmw60_door_FR",
        "bmw60_door_RL_sedan", "bmw60_door_RR_sedan",
        "bmw60_mirror_L", "bmw60_mirror_R",
        "bmw60_headlightframe_L", "bmw60_headlightframe_R",
        "bmw60_headlightglass_L", "bmw60_headlightglass_R",
        "bmw60_taillightframe_L", "bmw60_taillightframe_R",
        "bmw60_taillightglass_L", "bmw60_taillightglass_R",
        "bmw60_bumperbar_F", "bmw60_radsupport",
        cfg["bumper_F"], cfg["bumper_R"], cfg["tailgate"], cfg["lettering"],
    ]
    g = "_toner" if cfg["tinted"] else ""
    keep += ["bmw60_windshield" + g, "bmw60_backlight_sedan" + g,
             "bmw60_doorglass_FL" + g, "bmw60_doorglass_FR" + g,
             "bmw60_doorglass_RL_sedan" + g, "bmw60_doorglass_RR_sedan" + g]
    b = "_sport" if cfg["sport_brakes"] else ""
    keep += ["bmw60_brakedisc_FL" + b, "bmw60_brakedisc_FR" + b,
             "bmw60_brakedisc_RL" + b, "bmw60_brakedisc_RR" + b,
             "bmw60_caliper_F" + b, "bmw60_caliper_R" + b,
             "bmw60_hub_F", "bmw60_hub_R"]
    if cfg["interior"]:
        # Pominiete swiadomie: needle_speedo, needle_tacho, brakepedal, gaspedal,
        # signalstalk. Te obiekty leza w origin i maja location=(0,0,0), czyli GLB
        # nie niesie ich pozycji (w BeamNG ustawia je jbeam w runtime). Nie
        # zgadujemy ich miejsca - przy widoku z gory i tak sa niewidoczne.
        keep += ["bmw60_dash", "bmw60_seat_FL", "bmw60_seat_FR", "bmw60_seats_R",
                 cfg["steer"], "bmw60_decals_gauges"]
    if cfg["chassis"]:
        pref = ("bmw60_subframe", "bmw60_lowerarm", "bmw60_halfshaft", "bmw60_strut",
                "bmw60_spring", "bmw60_shock", "bmw60_swaybar", "bmw60_driveshaft",
                "bmw60_diff", "etk_")
        keep += [n for n in objs if n.startswith(pref)]
    return [n for n in keep if n in objs]


def build(cfg=None):
    conf = dict(STOCK_530I)
    if cfg:
        conf.update(cfg)
    objs = load()
    info = place(objs)
    if conf["drop"]:
        for n, o in objs.items():
            if not n.startswith(WHEEL_PARTS):
                o.location.z -= conf["drop"]
        bpy.context.view_layer.update()
    extra = mount_wheels(objs, conf["wheels"])
    keep = set(visible_set(conf, objs))
    for n, o in objs.items():
        o.hide_render = n not in keep
    for o in extra:
        o.hide_render = False
    return {"objects": objs, "extra": extra, "moved": info["moved"],
            "kept": info["kept"], "config": conf}
