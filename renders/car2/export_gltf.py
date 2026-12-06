"""Eksport auta do renderu na zywo (Filament) jako GLB.

    blender -b -P renders/car2/export_gltf.py -- [katalog_wyjsciowy] [podglad.png]

Domyslnie zapisuje do launcher/app/src/main/assets/car/e60.glb.

Co robi:
  1. Sklada seryjne 530i (assemble.py) i nadaje materialy (render_car.style).
  2. Usuwa wszystko, czego nie widac (warianty, podwozie, wnetrze).
  3. Decymuje same felgi. Zlozone auto ma 686 tys. trojkatow, z czego 447 tys.
     to felgi (110 tys. kazda, a na ekranie felga ma ok. 40 px). Nadwozia nie
     ruszamy - powody w decimate(). Wychodzi ok. 265 tys.
  4. Wypala cien kontaktowy (AO) na plaszczyznie pod autem. Cien jest czescia
     sceny 3D, wiec nie ma krawedzi kadru, o ktora moglby sie urwac.
  5. Eksportuje GLB (Y-up: wspolrzedne Blendera (x, y, z) -> glTF (x, z, -y)).
"""
import bpy
import os
import sys
import math
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import assemble            # noqa: E402
import render_car as rc    # noqa: E402

DEFAULT_OUT = os.path.normpath(os.path.join(HERE, "..", "..", "launcher", "app", "src",
                                            "main", "assets", "car"))
TARGET_RIM_TRIS = 5000     # felga po decymacji (reszta auta bez decymacji, patrz decimate)

SHADOW_RES = 512
SHADOW_SIZE = (3.9, 6.9)   # plaszczyzna cienia w metrach (szer. x dl.)
SHADOW_AO_DIST = 0.8
SHADOW_STRENGTH = 0.85
SHADOW_GAMMA = 1.3


def tris(o):
    o.data.calc_loop_triangles()
    return len(o.data.loop_triangles)


def apply_modifiers(o):
    with bpy.context.temp_override(object=o, active_object=o, selected_objects=[o],
                                   selected_editable_objects=[o]):
        for m in list(o.modifiers):
            bpy.ops.object.modifier_apply(modifier=m.name)


def purge_hidden():
    for o in list(bpy.data.objects):
        if o.type == "MESH" and o.hide_render:
            bpy.data.objects.remove(o, do_unlink=True)
    for o in list(bpy.data.objects):
        if o.type != "MESH":
            bpy.data.objects.remove(o, do_unlink=True)


# Wnetrze w aucie z ekranu Auto widac tylko przez przydymione szyby (Piotr: szyby
# polprzezroczyste) - wystarczy uproszczone. W kabinie (export_cabin) wnetrze jest glowne,
# tam decymacji wnetrza nie ma.
INTERIOR_PARTS = ("bmw60_dash", "bmw60_seat_", "bmw60_seats_R", "bmw60_steer", "bmw60_decals_gauges")


def decimate(interior_ratio=None):
    """Decymujemy WYLACZNIE felgi.

    Nadwozie zostaje nietkniete, z oryginalnymi normalami z GLB. Dwie proby
    decymacji nadwozia skonczyly sie zle, z tego samego powodu: modele aut z gier
    maja PODWOJNE powloki (panel zewnetrzny i wewnetrzny, odsuniety o milimetry,
    z normalnymi do srodka).
      - decymacja + ostre krawedzie po kacie: smugi na drzwiach, bo collapse
        zlepia obie powloki,
      - decymacja + przeniesienie normali z oryginalu: czarne trojkaty w calym
        nadwoziu, bo "najblizsza sciana" to czesto powloka wewnetrzna.
    Felgi to 447 tys. z 686 tys. trojkatow przy ok. 40 px srednicy na ekranie -
    tam decymacja daje najwiecej, a artefaktow nie widac.
    """
    before = after = 0
    for o in [o for o in bpy.data.objects if o.type == "MESH"]:
        n = tris(o)
        before += n
        ratio = None
        if o.name.startswith("rim_"):
            ratio = min(1.0, TARGET_RIM_TRIS / float(n))
        elif interior_ratio and o.name.startswith(INTERIOR_PARTS):
            ratio = interior_ratio
        if ratio is not None:
            m = o.modifiers.new("dec", "DECIMATE")
            m.decimate_type = "COLLAPSE"
            m.ratio = ratio
            m.use_collapse_triangulate = True
            apply_modifiers(o)
        after += tris(o)
    return before, after


def bake_shadow():
    cx = 0.0
    cy = 0.108   # srodek nadwozia w osi Y
    bpy.ops.mesh.primitive_plane_add(size=1.0, location=(cx, cy, 0.003))
    pl = bpy.context.object
    pl.name = "shadow"
    pl.scale = (SHADOW_SIZE[0], SHADOW_SIZE[1], 1.0)
    with bpy.context.temp_override(object=pl, active_object=pl, selected_objects=[pl],
                                   selected_editable_objects=[pl]):
        bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)

    w = SHADOW_RES
    h = int(SHADOW_RES * SHADOW_SIZE[1] / SHADOW_SIZE[0])
    bake = bpy.data.images.new("shadow_bake", w, h, alpha=False, float_buffer=True)

    mat = bpy.data.materials.new("shadow")
    mat.use_nodes = True
    nt = mat.node_tree
    tex = nt.nodes.new("ShaderNodeTexImage")
    tex.image = bake
    nt.nodes.active = tex                      # cel wypalania
    pl.data.materials.append(mat)

    sc = bpy.context.scene
    sc.render.engine = "CYCLES"
    sc.cycles.device = "CPU"
    sc.cycles.samples = 128
    if sc.world is None:
        sc.world = bpy.data.worlds.new("w")
    sc.world.light_settings.distance = SHADOW_AO_DIST
    with bpy.context.temp_override(object=pl, active_object=pl, selected_objects=[pl],
                                   selected_editable_objects=[pl]):
        bpy.ops.object.bake(type="AO")

    ao = np.array(bake.pixels[:], dtype=np.float32).reshape(h, w, 4)[:, :, 0]
    a = np.clip((1.0 - ao) * SHADOW_STRENGTH, 0.0, 1.0) ** SHADOW_GAMMA
    # Okno wygaszajace przy brzegach plaszczyzny - na wypadek, gdyby AO siegalo
    # dalej niz plaszczyzna. Cien ma zejsc do zera, zanim skonczy sie geometria.
    yy, xx = np.meshgrid(np.linspace(-1, 1, h), np.linspace(-1, 1, w), indexing="ij")
    win = np.clip((1.0 - np.maximum(np.abs(xx), np.abs(yy))) / 0.18, 0.0, 1.0)
    a *= win

    out = bpy.data.images.new("shadow_tex", w, h, alpha=True)
    rgba = np.zeros((h, w, 4), dtype=np.float32)
    rgba[:, :, 3] = a
    out.pixels = rgba.ravel().tolist()
    out.pack()

    # material do eksportu: czarny, alfa z tekstury, mieszanie przezroczyste
    nt.nodes.clear()
    o_node = nt.nodes.new("ShaderNodeOutputMaterial")
    bsdf = nt.nodes.new("ShaderNodeBsdfPrincipled")
    t2 = nt.nodes.new("ShaderNodeTexImage")
    t2.image = out
    bsdf.inputs["Base Color"].default_value = (0, 0, 0, 1)
    bsdf.inputs["Roughness"].default_value = 1.0
    bsdf.inputs["Metallic"].default_value = 0.0
    if "Specular IOR Level" in bsdf.inputs:
        bsdf.inputs["Specular IOR Level"].default_value = 0.0
    nt.links.new(t2.outputs["Alpha"], bsdf.inputs["Alpha"])
    nt.links.new(bsdf.outputs[0], o_node.inputs[0])
    if hasattr(mat, "surface_render_method"):
        mat.surface_render_method = "BLENDED"   # Blender 4.2+: alphaMode BLEND w glTF
    else:
        mat.blend_method = "BLEND"
    return pl, float(a.max())


def preview(path):
    sc = bpy.context.scene
    sc.render.engine = "BLENDER_WORKBENCH"
    sh = sc.display.shading
    sh.light = "STUDIO"
    sh.color_type = "SINGLE"          # jednolity kolor - widac samo cieniowanie
    sh.single_color = (0.62, 0.62, 0.64)
    sh.show_cavity = False
    sh.background_type = "VIEWPORT"
    sh.background_color = (0.16, 0.157, 0.149)
    sc.render.film_transparent = False
    sc.render.resolution_x, sc.render.resolution_y = 760, 420
    if hasattr(sc.render.image_settings, "media_type"):
        sc.render.image_settings.media_type = "IMAGE"
    sc.render.image_settings.file_format = "PNG"
    cd = bpy.data.cameras.new("pv")
    cam = bpy.data.objects.new("pv", cd)
    sc.collection.objects.link(cam)
    sc.camera = cam
    cd.lens = 55
    from mathutils import Vector
    cam.location = Vector((4.6, -6.2, 1.9))
    d = Vector((0.0, 0.0, 0.6)) - cam.location
    cam.rotation_euler = d.to_track_quat("-Z", "Y").to_euler()
    sc.render.filepath = path
    bpy.ops.render.render(write_still=True)
    bpy.data.objects.remove(cam, do_unlink=True)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    out_dir = argv[0] if argv else DEFAULT_OUT
    pv_path = argv[1] if len(argv) > 1 else None
    os.makedirs(out_dir, exist_ok=True)

    res = assemble.build({"interior": True})     # szyby sa polprzezroczyste
    rc.style(res)
    purge_hidden()
    before, after = decimate(interior_ratio=0.35)
    print("TRIS przed=%d po=%d" % (before, after))

    pl, amax = bake_shadow()
    print("CIEN max alfa=%.3f" % amax)

    if pv_path:
        preview(pv_path)

    glb = os.path.join(out_dir, "e60.glb")
    bpy.ops.export_scene.gltf(
        filepath=glb,
        export_format="GLB",
        use_visible=True,
        export_apply=True,
        export_yup=True,
        export_cameras=False,
        export_lights=False,
        export_animations=False,
        # Draco: bez kompresji GLB mial 8.3 MB. gltfio (Filament) ma dekoder
        # KHR_draco_mesh_compression - sprawdzone w libgltfio-jni.so i na emulatorze.
        export_draco_mesh_compression_enable=True,
    )
    print("GLB %s  %.2f MB" % (glb, os.path.getsize(glb) / 1048576.0))
    print("EXPORT_DONE")


if __name__ == "__main__":
    main()
