"""Eksport wszystkich modeli auta naraz, zeby nigdy sie nie rozjechaly (autor: kabina na
Komforcie ma dziedziczyc wyglad auta z ekranu Auto). Oba eksporty uzywaja tego samego
skladania (assemble.build: m.in. obnizenie budy) i tego samego stylu (render_car.style:
lakier, lampy, czarne nerki i wlot, szyby).

    blender -b --factory-startup -P renders/car2/export_all.py

Kazdy eksport w osobnym procesie Blendera - oba skrypty zaczynaja od czystej sceny.
"""
import os
import subprocess
import sys

import bpy

HERE = os.path.dirname(os.path.abspath(__file__))
for script in ("export_gltf.py", "export_cabin.py"):
    print("=== %s" % script, flush=True)
    r = subprocess.run([bpy.app.binary_path, "-b", "--factory-startup", "-P", os.path.join(HERE, script)],
                       capture_output=True, text=True)
    for line in r.stdout.splitlines():
        if line.startswith(("TRIS", "GLB", "CIEN", "CIECIE", "FOTEL", "EXPORT_DONE", "Error", "Traceback")):
            print(line, flush=True)
    if r.returncode != 0 or "GLB " not in r.stdout:
        print(r.stderr[-2000:])
        sys.exit("eksport %s nie wyszedl" % script)
print("ALL_DONE")
