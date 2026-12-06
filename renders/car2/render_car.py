"""Rendery i sekwencje animacji z modelu car2.

    blender -b -P renders/car2/render_car.py -- still <out.webp> [W H probki]
    blender -b -P renders/car2/render_car.py -- intro <outdir>   [W H probki klatki]
    blender -b -P renders/car2/render_car.py -- spin  <outdir>   [W H probki klatki]
    blender -b -P renders/car2/render_car.py -- top   <out.webp> [W H probki]

UWAGA: sekwencje klatek (`intro`, `spin`) sa WYCOFANE - auto na ekranie Auto
renderuje sie na zywo (Filament, CarScene.kt; assety z export_gltf.py,
make_studio_hdr.py, solve_live_camera.py). Ten skrypt zostaje do statycznych
renderow z Cycles (np. do makiet w FigCraft). Tryby sekwencji dzialaja, ale
launcher z nich nie korzysta.

Klatki wychodza Z kanalem alfa (WEBP), z podloga jako shadow catcher - w alfie
zostaje sam cien. Launcher komponuje je na kolor karty.

Probowalem wersji bez alfy, z podloga i tlem w kolorze karty: tlo lapalo swiatlo
i wychodzil gradient zamiast plaskiego #2A2826, wiec obrazek odcinal sie na
karcie. Skomponowanie plaskiego tla w Blenderze tez nie wchodzi - AgX przesuwa
kolor, wiec #2A2826 nie wyszedlby dokladnie. Alfa kosztuje 4 bajty na piksel
zamiast 2, ale kolor karty mozna zmienic bez renderowania od nowa.
"""
import bpy
import os
import sys
import math
import numpy as np
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import assemble  # noqa: E402

# --- kolory z FigCrafta (kolekcja "Kolory", tryb Ciemny) ------------------
SURFACE = "#2A2826"      # tlo karty na ekranie Auto
# Lakier: szampan (docs/01) - BMW Kaschmirsilber metallic, jasny bez z metalicznym blyskiem.
# Wczesniej ciemny grafit #3B3835: na ciemnej karcie auto bylo bez koloru (Piotr, 18.11.2026).
PAINT = "#AA9E8A"
LENS = "#F4F2EE"         # klosz reflektora: prawie przezroczysty, odbija studio
TAIL_LENS = "#7A1E16"    # klosz tylnej lampy: przydymiona czerwien
CHROME = "#D2CFCA"       # odblysnik w reflektorze
RING = "#F6F2EA"         # ringi (angel eyes) - lekko swieca
GLASS = "#141312"
TIRE = "#171615"
RIM = "#8C8780"
INTERIOR = "#4A4541"
DARK = "#151413"

# Kamera dla ujecia 3/4 i dla obrotu. Klatka 0 sekwencji = to samo ujecie,
# wiec statyczny render i animacja sie zgadzaja.
# Ujecie docelowe = kadr z poprzedniego projektu (res/drawable-nodpi/e60_34.png):
# auto na 3/4 od przodu z lewej, lekko z gory.
#
# WAZNE: auto ma WYCHODZIC poza kadr. To celowy zabieg projektowy, nie usterka -
# przyciete nadwozie dodaje pazura. Nie domykamy sylwetki na sile.
# Przy ogniskowej 65 mm (sensor 36 mm) polowa FOV to atan(18/65) = 15.47 st,
# wiec szerokosc widzenia = 2 * R * tan(15.47) = 0.5536 * R.
# Ucinany ma byc TYL (uciekajacy za prawa krawedz), a przod - nerki i reflektory -
# widoczny caly z marginesem. Przy samym CAM_R (bez przesuniecia X) wychodzilo
# odwrotnie: zderzak lezal na lewej krawedzi, a tyl mial luz.
#
# Wartosci CAM_R i CAM_SHIFT_X/Y NIE sa dobierane na oko - liczy je
# solve_frame.py, rzutujac wierzcholki auta na kadr. Wynik:
#   przod 0.070 od lewej, tyl 1.045 (4.5% poza kadrem), dol 0.062, gora 0.955.
# Po zmianie modelu, kata albo rozmiaru klatki - przeliczyc solverem.
#
# Cien to osobna sprawa: on ucinac sie NIE moze (patrz fade_edges).
CAM_R = 6.86         # promien orbity w ujeciu docelowym
CAM_SHIFT_X = -0.1335  # ujemne przesuwa obraz w prawo
CAM_H = 2.45         # wysokosc kamery (ok. 12 st. nad celem)
CAM_LENS = 65.0      # dlugie szklo, zeby nie rozjezdzac proporcji
CAM_TARGET = (0.0, 0.05, 0.62)
# Podniesienie kadru przez przesuniecie sensora, a nie przez zmiane celu kamery:
# daje margines pod autem (cien nie dotyka ramki) bez ruszania perspektywy.
# Ujemna wartosc przesuwa obraz w gore. U gory i tak byl zapas.
CAM_SHIFT_Y = -0.0383
HERO_ANGLE = 36.0    # stopnie; 0 = widok z przodu

# Najazd: subtelny. Zaczynamy dalej i o kilkanascie stopni obok, dojezdzamy do
# ujecia docelowego. Zadnych obrotow wokol wlasnej osi - ostatnia klatka ma byc
# dokladnie kadrem z poprzedniego projektu.
INTRO_R_MUL = 1.34       # na starcie kamera jest o tyle dalej
INTRO_ANGLE_DELTA = -15.0  # i o tyle stopni obok
INTRO_H_DELTA = 0.55     # i nieco wyzej


def srgb(h, a=1.0):
    h = h.lstrip("#")
    c = [int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    lin = tuple((x / 12.92 if x <= 0.04045 else ((x + 0.055) / 1.055) ** 2.4) for x in c)
    return lin + (a,)


def _blend(m, alpha):
    """Przezroczystosc, ktora eksporter glTF zapisze jako alphaMode BLEND (Filament: sortowana)."""
    if alpha < 1.0:
        if hasattr(m, "surface_render_method"):
            m.surface_render_method = "BLENDED"
        if hasattr(m, "blend_method"):
            m.blend_method = "BLEND"


def set_mat(name, col, metal=0.0, rough=0.5, coat=0.0, alpha=1.0, emit=0.0, coat_rough=0.03):
    m = bpy.data.materials.get(name)
    if not m:
        return False
    m.use_nodes = True
    nt = m.node_tree
    nt.nodes.clear()
    out = nt.nodes.new("ShaderNodeOutputMaterial")
    b = nt.nodes.new("ShaderNodeBsdfPrincipled")
    b.inputs["Base Color"].default_value = srgb(col)
    b.inputs["Metallic"].default_value = metal
    b.inputs["Roughness"].default_value = rough
    if "Coat Weight" in b.inputs:
        b.inputs["Coat Weight"].default_value = coat
        if coat > 0 and "Coat Roughness" in b.inputs:
            b.inputs["Coat Roughness"].default_value = coat_rough
    if emit > 0:
        b.inputs["Emission Color"].default_value = srgb(col)
        b.inputs["Emission Strength"].default_value = emit
    b.inputs["Alpha"].default_value = alpha
    _blend(m, alpha)
    nt.links.new(b.outputs[0], out.inputs[0])
    return True


def new_mat(name, col, metal=0.0, rough=0.5, alpha=1.0, spec=None):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = srgb(col)
    b.inputs["Metallic"].default_value = metal
    b.inputs["Roughness"].default_value = rough
    b.inputs["Alpha"].default_value = alpha
    if spec is not None and "Specular IOR Level" in b.inputs:
        b.inputs["Specular IOR Level"].default_value = spec
    _blend(m, alpha)
    return m


def reassign(obj_name, new, only=None):
    """Sciany obiektu (wszystkie albo tylko z materialem `only`) dostaja material `new`."""
    o = bpy.data.objects.get(obj_name)
    if o is None or o.type != "MESH":
        return 0
    me = o.data
    names = [m.name if m else "" for m in me.materials]
    if new.name not in names:
        me.materials.append(new)
        names.append(new.name)
    idx = names.index(new.name)
    n = 0
    for p in me.polygons:
        if only is None or names[p.material_index] == only:
            p.material_index = idx
            n += 1
    return n


def style_lamps():
    """Lampy (Piotr: „wygladaja jakby ich nie bylo"). W modelu klosze reflektorow i halogenow
    maja material szyb (bastion_glass: nieprzezroczysty, prawie czarny), a klosze tylnych lamp
    etk800_glass - tez czarny. Przykrywaly cale wnetrze lamp. Do tego wnetrze obudowy
    reflektora ma material lakieru (sunburst) zamiast odblysnika."""
    lens = new_mat("lamp_lens", LENS, rough=0.02, alpha=0.12)
    tail = new_mat("lamp_lens_tail", TAIL_LENS, rough=0.05, alpha=0.45)
    chrome = new_mat("lamp_chrome", CHROME, metal=1.0, rough=0.12)
    for side in ("L", "R"):
        reassign(f"bmw60_headlightglass_{side}", lens)
        reassign(f"bmw60_taillightglass_{side}", tail)
        reassign(f"bmw60_headlightframe_{side}", chrome, only="sunburst")
    reassign("bmw60_bumper_F_b_stock", lens, only="bastion_glass")        # klosze halogenow
    # odblysniki i zarowki - jasne, gladkie; ringi i swiatla postojowe lekko swieca
    for n in ("gle_headlight", "gle_highlight"):
        set_mat(n, CHROME, metal=1.0, rough=0.1)
    for n in ("gle_runninglight", "sw221_ambient_b"):
        set_mat(n, RING, rough=0.2, emit=1.5)
    set_mat("gle_foglight", CHROME, metal=1.0, rough=0.15)


# Ciemny, blyszczacy plastik nerek i dolnego wlotu (Piotr: czysta czern i mat wygladaly zle;
# zdjecie E60 przedlift - ciemnoszary plastik z polyskiem).
TRIM = "#232322"
# Skora zderzaka to wyspy >= 398 scian (gorna 1463, dolna ~400), nerki maja najwyzej 312.
SKIN_MIN = 350


def _islands(me):
    """Wyspy scian (polaczone krawedziami) siatki: lista list indeksow scian."""
    import bmesh
    bm = bmesh.new()
    bm.from_mesh(me)
    bm.faces.ensure_lookup_table()
    seen = set()
    out = []
    for f in bm.faces:
        if f.index in seen:
            continue
        st = [f]
        seen.add(f.index)
        cur = []
        while st:
            g = st.pop()
            cur.append(g.index)
            for e in g.edges:
                for h in e.link_faces:
                    if h.index not in seen:
                        seen.add(h.index)
                        st.append(h)
        out.append(cur)
    bm.free()
    return out


def black_kidneys():
    """Nerki i dolny wlot w ciemnym plastiku (Piotr, 18.11.2026).

    W tym modelu oba sa czescia siatki zderzaka bez osobnego materialu. Pudelka wspolrzednych
    lapaly tez skore zderzaka wokol (czern „wylewala sie" poza nerki i pod wlot), wiec wybor
    idzie po geometrii (wspolrzedne siatki = auto przed obnizeniem):
      - nerki: osobne wyspy siatki (ramka, pierscien, tlo, zeberka) w srodku przodu
        (|x| < 0,34, z > 0,58, y < -2,10) - cale, bez chromowanej ramki (Piotr),
      - dolny wlot: pas jest dolna czescia duzej wyspy skory zderzaka. Od gory ogranicza go
        polka (wyspa |x| <= 0,72, z 0,36-0,45, wchodzi w glab i opada na koncach) - granica
        to jej przednia, najwyzsza krawedz; od dolu przetloczenie na z ~0,345. Bierzemy sciany
        skory miedzy nimi oraz wszystkie drobne wyspy w pasie (polka, listwy, poprzeczka,
        zeberka, obudowy halogenow).
    """
    o = bpy.data.objects.get("bmw60_bumper_F_b_stock")
    if o is None:
        return 0
    me = o.data
    # nerki z polyskiem jak na zdjeciu; wlot satynowy - polki skierowane w gore przy polysku
    # odbijaly lampe studia jako jasne smugi
    me.materials.append(new_mat("front_trim", TRIM, rough=0.3))
    idx = len(me.materials) - 1
    me.materials.append(new_mat("intake_trim", TRIM, rough=0.62, spec=0.25))
    idx_in = len(me.materials) - 1
    names = [x.name if x else "" for x in me.materials]
    isl = _islands(me)
    P = me.polygons
    V = me.vertices

    def box(c):
        xs = [P[i].center.x for i in c]; ys = [P[i].center.y for i in c]; zs = [P[i].center.z for i in c]
        return min(xs), max(xs), min(ys), max(ys), min(zs), max(zs)

    picked = set()          # nerki
    intake = set()          # wlot
    top_line = []          # wierzcholki polki nad wlotem (gorna krawedz pasa)
    for c in isl:
        x0, x1, y0, y1, z0, z1 = box(c)
        mats = {names[P[i].material_index] for i in c}
        if mats != {"sunburst"} or len(c) >= SKIN_MIN:     # duze wyspy = skora zderzaka
            continue
        if max(abs(x0), abs(x1)) < 0.34 and z0 > 0.58 and y1 < -2.10:          # nerki
            picked.update(c)
        elif max(abs(x0), abs(x1)) <= 0.73 and 0.34 < z0 and z1 < 0.47 and y1 < -1.8:
            intake.update(c)        # wlot: polka, listwy, poprzeczka, zeberka, obudowy halogenow
            if x1 - x0 > 1.0 and z1 - z0 > 0.05:
                top_line += [V[v].co for i in c for v in P[i].vertices]

    def z_top(x):
        # przednia (najwyzsza) krawedz polki w tym miejscu - polka schodzi w glab i w dol
        # w srodku (otwor z zeberkami) polki nie ma - bierzemy najblizsze miejsce, gdzie jest
        if not top_line:
            return None
        d = min(abs(v.x - x) for v in top_line)
        return max(v.z for v in top_line if abs(v.x - x) < d + 0.025)

    for c in isl:
        if len(c) < SKIN_MIN:
            continue
        for i in c:
            p = P[i]
            cx, cy, cz = p.center
            if abs(cx) > 0.72 or cy > -1.80 or cz < 0.345:     # -1,80: tez zeberka w glebi srodkowego otworu
                continue
            zt = z_top(cx)
            if zt is not None and cz < zt:
                intake.add(i)

    for i in picked:
        P[i].material_index = idx
    for i in intake:
        P[i].material_index = idx_in
    return len(picked) + len(intake)


def style(res, paint=PAINT):
    """Materialy modelu to nazwy z BeamNG - nadpisujemy te, ktore widac."""
    # sunburst to lakier nadwozia: uzywa go 20 obiektow (nadwozie, zderzaki, maska)
    # metalik pod bezbarwnym lakierem: baza z blyskiem (metal 0.75, rough 0.32), na wierzchu
    # gladki clearcoat - daje ostre odbicia studia, po ktorych widac ksztalt i kolor
    for n in ("sunburst", "pokras", "bmw60_pup2", "bmw60_pup3"):
        set_mat(n, paint, metal=0.75, rough=0.32, coat=1.0)
    # szyby polprzezroczyste, przydymione (Piotr) - przez nie widac wnetrze
    set_mat("bastion_glass", GLASS, rough=0.05, alpha=0.65)
    set_mat("etk800_glass", GLASS, rough=0.08, alpha=0.65)
    set_mat("mirror", RIM, metal=1.0, rough=0.25)
    set_mat("chr", RIM, metal=1.0, rough=0.22)
    for n in ("bmw60_interior", "bmw60_interior2", "bmw60_ekr", "carpet1", "rem", "red4"):
        set_mat(n, INTERIOR, rough=0.7)
    for n in ("etk800", "sss.001", "body4", "dinamiki", "bmw60_speet",
              "rs4", "stroc", "abs", "wheel.4", "bmw60_geod3", "speet12"):
        set_mat(n, DARK, rough=0.6)
    # belka zderzaka i chlodnica - widac je przez otwory nerek i wlotu
    set_mat("etk800.001", "#151413", rough=0.6)
    for n in ("gle_brake", "gle_krasni_L", "gle_krasni_R"):
        set_mat(n, "#8E2A1E", rough=0.25)
    set_mat("gle_reverselight", CHROME, metal=1.0, rough=0.15)
    for n in ("gle_signal_L", "gle_signal_R"):
        set_mat(n, "#C9C4BC", metal=0.6, rough=0.2)
    style_lamps()
    black_kidneys()

    m_tire = new_mat("tire_rubber", TIRE, rough=0.85)
    m_rim = new_mat("rim_metal", RIM, metal=0.9, rough=0.3)
    for o in res["extra"]:
        o.data.materials.clear()
        o.data.materials.append(m_tire if o.name.startswith("tire") else m_rim)


def setup_scene(W, H, samples):
    sc = bpy.context.scene
    sc.render.engine = "CYCLES"
    sc.cycles.device = "CPU"
    sc.cycles.samples = samples
    sc.cycles.use_denoising = True
    sc.render.resolution_x = W
    sc.render.resolution_y = H
    sc.render.resolution_percentage = 100
    sc.render.film_transparent = True
    if hasattr(sc.render.image_settings, "media_type"):
        sc.render.image_settings.media_type = "IMAGE"   # Blender 5: przed file_format
    sc.render.image_settings.file_format = "WEBP"
    sc.render.image_settings.color_mode = "RGBA"
    # 100 = bezstratnie. Przy 90 stratna kompresja alfy podnosila przezroczyste
    # tlo do ok. 0.20 zamiast 0, przez co wokol auta szla szara mgla, a cien
    # wygladal na uciety przez ramke. Klatka rosnie z 16 do ok. 40 kB - warto.
    sc.render.image_settings.quality = 100
    sc.view_settings.view_transform = "AgX"

    w = bpy.data.worlds.new("w")
    sc.world = w
    w.use_nodes = True
    w.node_tree.nodes["Background"].inputs[0].default_value = srgb(SURFACE)
    # Swiatlo swiata = 0. Przy wlaczonym tle shadow catcher dawal STALA alfe 0.20
    # na calej plaszczyznie (podloga zaslania mu polowe nieba), wiec kazda klatka
    # miala przy krawedziach szara mgle i cien wygladal na uciety przez ramke.
    # Swiatla powierzchniowe w zupelnosci wystarcza.
    w.node_tree.nodes["Background"].inputs[1].default_value = 0.0

    # Shadow catcher: podloga nie renderuje sie sama, zostawia tylko cien w alfie.
    bpy.ops.mesh.primitive_plane_add(size=40, location=(0, 0, 0))
    floor = bpy.context.object
    floor.name = "floor"
    floor.is_shadow_catcher = True
    floor.data.materials.append(new_mat("floor_mat", SURFACE, rough=0.9))

    def area(name, loc, size, energy, col="#FFF6EC"):
        lt = bpy.data.lights.new(name, "AREA")
        lt.energy = energy
        lt.size = size
        lt.color = srgb(col)[:3]
        ob = bpy.data.objects.new(name, lt)
        sc.collection.objects.link(ob)
        ob.location = loc
        d = Vector(CAM_TARGET) - ob.location
        ob.rotation_euler = d.to_track_quat("-Z", "Y").to_euler()
        return ob

    # Swiatla dobrane tak, zeby cien byl KONTAKTOWY - zwarty, tuz pod autem.
    # Kadr docelowy jest ciasny, wiec cien rzucany z niska ucinalby sie o krawedz.
    # Dlatego dominuje duza lampa z gory, a boczna stoi wysoko (ok. 53 st.).
    # Rozmiar lampy gornej decyduje o rozlewaniu sie cienia. Przy 8.0 mial tak
    # szeroka penumbre, ze ogon dochodzil do dolnej krawedzi kadru; 3.0 sciaga go
    # pod auto. Podniesiona wyzej, zeby cien nie wychodzil przed zderzak.
    area("top", (0.0, 0.2, 7.2), 3.0, 1500)
    area("key", (2.6, -3.0, 5.2), 4.0, 650)
    area("fill", (-4.0, 1.5, 3.2), 4.0, 260)
    area("rim", (-1.0, 4.6, 2.6), 3.0, 380, "#E8EEF5")
    return sc


def put_camera(sc, angle_deg, radius=None, height=None):
    cam = sc.camera
    if cam is None:
        cd = bpy.data.cameras.new("cam")
        cam = bpy.data.objects.new("cam", cd)
        sc.collection.objects.link(cam)
        sc.camera = cam
    cam.data.lens = CAM_LENS
    cam.data.shift_x = CAM_SHIFT_X
    cam.data.shift_y = CAM_SHIFT_Y
    r = CAM_R if radius is None else radius
    h = CAM_H if height is None else height
    a = math.radians(angle_deg)
    cam.location = Vector((r * math.sin(a), -r * math.cos(a), h))
    d = Vector(CAM_TARGET) - cam.location
    cam.rotation_euler = d.to_track_quat("-Z", "Y").to_euler()
    return cam


def ease_out(t):
    """Wyhamowanie na koncu - najazd ma osiasc miekko, nie zatrzymac sie w miejscu."""
    return 1.0 - (1.0 - t) ** 3


def intro_camera(sc, i, n):
    """Klatka i z n najazdu. Ostatnia klatka = dokladnie ujecie docelowe."""
    t = ease_out(i / float(n - 1)) if n > 1 else 1.0
    r = CAM_R * (INTRO_R_MUL + (1.0 - INTRO_R_MUL) * t)
    h = CAM_H + INTRO_H_DELTA * (1.0 - t)
    a = HERO_ANGLE + INTRO_ANGLE_DELTA * (1.0 - t)
    return put_camera(sc, a, radius=r, height=h)


# Podloga siega do krawedzi kadru, wiec ogon cienia zawsze tam dochodzi i urywa
# sie na ramce. Cofanie kamery tego nie rozwiazuje - zmniejsza tylko auto.
# Zamiast tego wygaszamy alfe przy krawedziach, zeby cien sie WYTRACAL.
#
# Wygaszanie dotyczy WYLACZNIE cienia. Nadwozie ma byc przyciete ostro - auto
# wychodzace poza kadr to celowy zabieg projektowy.
#
# OGRANICZENIE, ktorego tu nie da sie dobrze rozwiazac: cien od auta odrozniamy
# po alfie (pasmo 0.60-0.85), a gesty cien tuz przed oponami ma alfe ~0.7, wiec
# czesc zostaje przy dolnej krawedzi. Kryterium "czarny piksel = cien" odpada,
# bo 9.7% pikseli auta (grill, opony) jest po AgX idealnie czarnych.
# Zrodlem problemu jest to, ze kadr renderu jest mniejszy niz karta, na ktorej
# lezy - wlasciwe rozwiazanie to canvas wielkosci karty albo render na zywo.
FADE_BOTTOM = 0.17   # ulamek wysokosci, na ktorym alfa cienia schodzi do zera
FADE_SIDE = 0.10     # to samo dla lewej i prawej krawedzi
FADE_TOP = 0.06



def fade_edges(path):
    img = bpy.data.images.load(path)
    img.colorspace_settings.name = "Non-Color"   # bez konwersji przy odczycie
    w, h = img.size
    px = np.array(img.pixels[:], dtype=np.float32).reshape(h, w, 4)
    a = px[:, :, 3]

    rows = np.arange(h, dtype=np.float32)
    cols = np.arange(w, dtype=np.float32)
    f_bot = np.clip(rows / max(1.0, h * FADE_BOTTOM), 0.0, 1.0)        # wiersz 0 = dol
    f_top = np.clip((h - 1 - rows) / max(1.0, h * FADE_TOP), 0.0, 1.0)
    f_left = np.clip(cols / max(1.0, w * FADE_SIDE), 0.0, 1.0)
    f_right = np.clip((w - 1 - cols) / max(1.0, w * FADE_SIDE), 0.0, 1.0)
    f = np.minimum(f_bot, f_top)[:, None] * np.minimum(f_left, f_right)[None, :]

    # Rozroznienie po alfie, nie po kolorze: test pokazal, ze 9.7% pikseli auta
    # (grill, opony) jest po AgX idealnie czarnych, wiec kryterium "czarny = cien"
    # wycinaloby dziury w nadwoziu. Pasmo alfy tez nie jest idealne (gesty cien
    # przed oponami ma alfe ~0.7) - patrz CLAUDE.md, kierunek: render na zywo.
    solid = np.clip((a - 0.60) / (0.85 - 0.60), 0.0, 1.0)
    px[:, :, 3] = a * (solid + (1.0 - solid) * f)

    img.pixels = px.ravel().tolist()
    img.file_format = "WEBP"
    img.save()
    bpy.data.images.remove(img)


def render_to(sc, path, fade=True):
    sc.render.filepath = path
    bpy.ops.render.render(write_still=True)
    if fade and path.endswith(".webp"):
        fade_edges(path)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:]
    mode = argv[0] if argv else "still"
    out = argv[1]
    W = int(argv[2]) if len(argv) > 2 else 400
    H = int(argv[3]) if len(argv) > 3 else 252
    samples = int(argv[4]) if len(argv) > 4 else 96
    nframes = int(argv[5]) if len(argv) > 5 else 48

    res = assemble.build()
    style(res)
    sc = setup_scene(W, H, samples)

    if mode == "intro":
        os.makedirs(out, exist_ok=True)
        for i in range(nframes):
            intro_camera(sc, i, nframes)
            render_to(sc, os.path.join(out, "%03d.webp" % i))
            print("FRAME %d/%d" % (i + 1, nframes))
    elif mode == "spin":
        # Pelny obrot - nieuzywany na ekranie Auto, zostaje pod ekran customizacji.
        os.makedirs(out, exist_ok=True)
        for i in range(nframes):
            put_camera(sc, HERO_ANGLE + i * (360.0 / nframes))
            render_to(sc, os.path.join(out, "%03d.webp" % i))
            print("FRAME %d/%d" % (i + 1, nframes))
    elif mode == "top":
        cam = put_camera(sc, 0)
        cam.data.type = "ORTHO"
        cam.data.ortho_scale = 5.2
        cam.location = Vector((0, 0.1, 9.0))
        cam.rotation_euler = (0, 0, math.pi)
        render_to(sc, out)
    else:
        put_camera(sc, HERO_ANGLE)
        render_to(sc, out)
    print("RENDER_DONE")


# Blender ustawia __name__ == "__main__" dla skryptu z -P. Przy imporcie
# (solve_frame.py, testy) main() nie moze sie odpalic sam.
if __name__ == "__main__":
    main()
