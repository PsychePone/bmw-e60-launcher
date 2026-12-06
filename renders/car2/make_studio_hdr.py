"""Srodowisko studyjne (equirect HDR) dla renderu na zywo.

    blender -b -P renders/car2/make_studio_hdr.py -- [katalog_wyjsciowy]

Domyslnie zapisuje do launcher/app/src/main/assets/car/:
  studio.hdr  - panorama 1024x512, z niej Filament liczy odbicia (IBLPrefilterContext)
  env.json    - srednia radiancja panoramy jako SH pasma 0 (stale swiatlo rozproszone)

Wlasne srodowisko zamiast cudzego HDR: te same lampy co w render_car.py
(gorny softbox, key, fill, rim) plus dlugie paski swietlne, ktore daja na
lakierze typowe dla zdjec studyjnych linie odbic. Ciemna podloga, zeby dolne
partie nadwozia odbijaly ziemie, a nie swiatlo.

Filament na Androidzie nie ma filtra irradiancji, wiec swiatlo rozproszone
to stala (SH pasma 0) plus jedno swiatlo kierunkowe ustawione jak key -
kierunek podany wprost, bez zgadywania konwencji osi harmonik sferycznych.
"""
import bpy
import os
import sys
import json
import math
import numpy as np
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_OUT = os.path.normpath(os.path.join(HERE, "..", "..", "launcher", "app", "src",
                                            "main", "assets", "car"))
W, H = 1024, 512
CENTER = Vector((0.0, 0.05, 0.75))   # skad "patrzy" auto


def emit_mat(name, rgb, strength):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    nt = m.node_tree
    nt.nodes.clear()
    out = nt.nodes.new("ShaderNodeOutputMaterial")
    em = nt.nodes.new("ShaderNodeEmission")
    em.inputs["Color"].default_value = (rgb[0], rgb[1], rgb[2], 1.0)
    em.inputs["Strength"].default_value = strength
    nt.links.new(em.outputs[0], out.inputs[0])
    return m


def panel(name, size, loc, strength, rgb=(1.0, 0.97, 0.93), aim=None):
    bpy.ops.mesh.primitive_plane_add(size=1.0, location=loc)
    p = bpy.context.object
    p.name = name
    p.scale = (size[0], size[1], 1.0)
    target = Vector(aim) if aim else CENTER
    d = target - p.location
    # plaszczyzna swieci wzdluz lokalnego +Z, kierujemy ja na auto
    p.rotation_euler = d.to_track_quat("Z", "Y").to_euler()
    p.data.materials.append(emit_mat(name, rgb, strength))
    return p


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    out_dir = argv[0] if argv else DEFAULT_OUT
    os.makedirs(out_dir, exist_ok=True)

    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc = bpy.context.scene
    sc.render.engine = "CYCLES"
    sc.cycles.device = "CPU"
    sc.cycles.samples = 16
    sc.render.resolution_x, sc.render.resolution_y = W, H
    sc.render.resolution_percentage = 100
    sc.render.film_transparent = False

    w = bpy.data.worlds.new("studio")
    sc.world = w
    w.use_nodes = True
    w.node_tree.nodes["Background"].inputs[0].default_value = (0.034, 0.032, 0.030, 1)
    w.node_tree.nodes["Background"].inputs[1].default_value = 1.0

    # ciemna podloga
    bpy.ops.mesh.primitive_plane_add(size=80.0, location=(0, 0, 0))
    bpy.context.object.data.materials.append(emit_mat("floor", (0.012, 0.0115, 0.011), 1.0))

    panel("top", (4.0, 7.0), (0.0, 0.1, 5.0), 3.0, aim=(0.0, 0.1, 0.0))
    panel("key", (2.4, 1.6), (3.4, -3.6, 3.0), 6.0)
    panel("fill", (3.0, 2.0), (-4.2, 1.5, 2.2), 1.2)
    panel("rim", (2.0, 1.2), (-1.0, 4.8, 2.2), 3.0, rgb=(0.91, 0.94, 0.98))
    # paski swietlne: poziome linie odbic wzdluz boku i maski
    panel("strip_side", (0.22, 7.0), (5.6, 0.1, 1.55), 4.0, aim=(0.0, 0.1, 1.55))
    panel("strip_front", (6.0, 0.22), (0.0, -5.4, 2.3), 3.0, aim=(0.0, 0.0, 2.3))

    cd = bpy.data.cameras.new("pano")
    cd.type = "PANO"
    if hasattr(cd, "panorama_type"):
        cd.panorama_type = "EQUIRECTANGULAR"
    else:
        cd.cycles.panorama_type = "EQUIRECTANGULAR"
    cam = bpy.data.objects.new("pano", cd)
    sc.collection.objects.link(cam)
    sc.camera = cam
    cam.location = CENTER
    cam.rotation_euler = (math.pi / 2, 0.0, 0.0)   # srodek panoramy = +Y Blendera

    if hasattr(sc.render.image_settings, "media_type"):
        sc.render.image_settings.media_type = "IMAGE"
    sc.render.image_settings.file_format = "HDR"
    sc.render.image_settings.color_mode = "RGB"
    hdr = os.path.join(out_dir, "studio.hdr")
    sc.render.filepath = hdr
    bpy.ops.render.render(write_still=True)

    img = bpy.data.images.load(hdr)
    px = np.array(img.pixels[:], dtype=np.float32).reshape(H, W, 4)[:, :, :3]
    lat = (np.arange(H, dtype=np.float32) + 0.5) / H * math.pi - math.pi / 2  # wiersz 0 = dol
    wgt = np.cos(lat)[:, None, None]
    mean = (px * wgt).sum(axis=(0, 1)) / (wgt.sum() * W)
    with open(os.path.join(out_dir, "env.json"), "w") as f:
        json.dump({"sh0": [round(float(v), 5) for v in mean],
                   "peak": round(float(px.max()), 3)}, f)
    print("HDR %s  %.2f MB  srednia=%s  szczyt=%.2f"
          % (hdr, os.path.getsize(hdr) / 1048576.0, np.round(mean, 4), px.max()))
    print("HDR_DONE")


if __name__ == "__main__":
    main()
