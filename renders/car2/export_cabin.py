"""Auto bez dachu, z wnetrzem - ekran Komfort. -> launcher/app/src/main/assets/car/cabin.glb

    blender -b --factory-startup -P renders/car2/export_cabin.py -- [podglad_gora.png podglad_tyl.png]

Ten sam model i te same materialy co auto na ekranie Auto (assemble + render_car.style),
plus wnetrze. Dach wycinamy, wnetrza nie:
  - szyby usuwamy w calosci (z gory i tak zaslanialyby wnetrze odbiciami),
  - karoserie i drzwi przecinamy plaszczyzna Z_CUT (linia okien) i usuwamy to,
    co nad nia - w karoserii tylko w obrebie kabiny (od dolnej krawedzi szyby
    przedniej do dolnej krawedzi tylnej), zeby nie ruszyc klapy i blotnikow,
  - fotele, deska, kierownica, kanapa i lusterka to osobne obiekty: zostaja cale
    (zaglowki siegaja wyzej niz Z_CUT i tak ma byc).
Przednie fotele dostaja materialy grzania jak na ekranie fotela (export_seat), z
przedrostkiem kierowca_ / pasazer_, zeby launcher grzal je osobno.
"""
import os
import sys

import bmesh
import bpy
from mathutils import Matrix, Vector

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import assemble            # noqa: E402
import export_gltf as eg   # noqa: E402
import export_seat as es   # noqa: E402
import render_car as rc    # noqa: E402

OUT = os.path.normpath(os.path.join(HERE, "..", "..", "launcher", "app", "src", "main", "assets", "car", "cabin.glb"))
# Wysokosci podane dla budy w polozeniu z modelu; buda jest obnizona o assemble "drop",
# wiec plaszczyzny ciecia jada razem z nia.
DROP = assemble.STOCK_530I["drop"]
Z_CUT = 1.05 - DROP        # linia okien: dolna krawedz szyb drzwi 1.008-1.043 m (przed obnizeniem)
# Za dachem (pod tylna szyba) tniemy wyzej: dolna krawedz tylnej szyby jest na
# 1.108 m, a pod nia lezy polka - cieta na Z_CUT zostawiala dziure do bagaznika.
Z_REAR = 1.12 - DROP
GLASS = ("bmw60_windshield", "bmw60_backlight_sedan", "bmw60_doorglass_")
CUT_FULL = ("bmw60_door_",)            # caly obiekt nad Z_CUT precz (ramy okien)
CUT_CABIN = ("bmw60_body_sedan",)      # tylko w obrebie kabiny
SEATS = {"bmw60_seat_FL": "kierowca_", "bmw60_seat_FR": "pasazer_"}


def bbox_world(o):
    ws = [o.matrix_world @ Vector(c) for c in o.bound_box]
    return Vector([min(w[i] for w in ws) for i in range(3)]), Vector([max(w[i] for w in ws) for i in range(3)])


def cut(o, y_range=None, rear_from=None):
    eg.apply_modifiers(o)
    me = o.data
    me.transform(o.matrix_world)       # wspolrzedne auta
    o.matrix_world = Matrix.Identity(4)
    bm = bmesh.new()
    bm.from_mesh(me)
    geom = list(bm.verts) + list(bm.edges) + list(bm.faces)
    bmesh.ops.bisect_plane(bm, geom=geom, plane_co=(0, 0, Z_CUT), plane_no=(0, 0, 1))
    gone = []
    for f in bm.faces:
        c = f.calc_center_median()
        z = Z_REAR if rear_from is not None and c.y > rear_from else Z_CUT
        if c.z > z and (y_range is None or y_range[0] <= c.y <= y_range[1]):
            gone.append(f)
    bmesh.ops.delete(bm, geom=gone, context="FACES")
    bm.to_mesh(me)
    bm.free()
    return len(gone)


def preview(path, view):
    sc = bpy.context.scene
    sc.render.engine = "BLENDER_WORKBENCH"
    sc.display.shading.color_type = "MATERIAL"
    sc.display.shading.light = "STUDIO"
    sc.render.resolution_x, sc.render.resolution_y = (500, 900) if view == "top" else (900, 600)
    sc.render.film_transparent = True
    cam_data = bpy.data.cameras.new("pv")
    cam = bpy.data.objects.new("pv", cam_data)
    sc.collection.objects.link(cam)
    sc.camera = cam
    target = Vector((0, 0.1, 0.7))
    if view == "top":
        cam_data.type = "ORTHO"
        cam_data.ortho_scale = 5.6
        cam.location = (0, 0.1, 12)
    else:
        cam_data.lens = 45
        cam.location = (2.6, 6.0, 4.2)     # 3/4 z tylu, z gory
    cam.rotation_euler = (target - cam.location).to_track_quat("-Z", "Y").to_euler()
    if view == "top":
        cam.rotation_euler = (0, 0, 0)
    sc.render.image_settings.media_type = "IMAGE"
    sc.render.image_settings.file_format = "PNG"
    sc.render.filepath = path
    bpy.ops.render.render(write_still=True)
    bpy.data.objects.remove(cam, do_unlink=True)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    res = assemble.build({"interior": True})
    rc.style(res)
    eg.purge_hidden()
    objs = {o.name: o for o in bpy.data.objects if o.type == "MESH"}

    ws_min, _ = bbox_world(objs["bmw60_windshield"])
    bl_min, bl_max = bbox_world(objs["bmw60_backlight_sedan"])
    cabin_y = (ws_min.y, bl_max.y)
    print("KABINA y %.3f..%.3f" % cabin_y)

    for n in list(objs):
        if n.startswith(GLASS):
            bpy.data.objects.remove(objs.pop(n), do_unlink=True)
    for n, o in objs.items():
        if n.startswith(CUT_FULL):
            print("CIECIE %s: %d scian" % (n, cut(o)))
        elif n.startswith(CUT_CABIN):
            print("CIECIE %s: %d scian (kabina)" % (n, cut(o, cabin_y, rear_from=bl_min.y)))
    for n, prefix in SEATS.items():
        print("FOTEL %s: %s" % (n, es.assign_seat_materials(objs[n], prefix, es.CUSHION_MAX_Y)))

    before, after = eg.decimate()
    print("TRIS przed=%d po=%d" % (before, after))
    pl, amax = eg.bake_shadow()
    print("CIEN max alfa=%.3f" % amax)

    if len(argv) >= 2:
        preview(argv[0], "top")
        preview(argv[1], "rear")

    bpy.ops.export_scene.gltf(
        filepath=OUT, export_format="GLB", use_visible=True, export_apply=True, export_yup=True,
        export_cameras=False, export_lights=False, export_animations=False,
        export_draco_mesh_compression_enable=True,
    )
    print("GLB %s  %.2f MB" % (OUT, os.path.getsize(OUT) / 1048576.0))
    print("EXPORT_DONE")


if __name__ == "__main__":
    main()
