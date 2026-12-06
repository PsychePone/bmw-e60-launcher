import bpy, sys, math
from mathutils import Vector
argv=sys.argv[sys.argv.index('--')+1:]
mode=argv[0]; out=argv[1]; W=int(argv[2]); H=int(argv[3]); S=int(argv[4])
cam_loc=tuple(map(float,argv[5].split(','))) if len(argv)>5 else (4.0,5.6,2.6)
tgt=tuple(map(float,argv[6].split(','))) if len(argv)>6 else (0,-0.4,1.4)
import os; bpy.ops.wm.open_mainfile(filepath=os.path.join(os.path.dirname(os.path.abspath(__file__)),"seat.blend"))
sc=bpy.context.scene
for o in list(bpy.data.objects):
    if o.type in ('LIGHT','CAMERA'): bpy.data.objects.remove(o)
def hexc(h):
    h=h.lstrip('#'); c=[int(h[i:i+2],16)/255 for i in (0,2,4)]
    return tuple((x/12.92 if x<=0.04045 else ((x+0.055)/1.055)**2.4) for x in c)+(1,)
def pm(name,col,rough,sheen=0.3,metal=0.0,coat=0.0):
    m=bpy.data.materials.new(name); m.use_nodes=True; b=m.node_tree.nodes['Principled BSDF']
    b.inputs['Base Color'].default_value=hexc(col); b.inputs['Roughness'].default_value=rough
    b.inputs['Sheen Weight'].default_value=sheen; b.inputs['Metallic'].default_value=metal; b.inputs['Coat Weight'].default_value=coat; return m
def em(col,s):
    m=bpy.data.materials.new('glow'); m.use_nodes=True; nt=m.node_tree; nt.nodes.clear()
    o=nt.nodes.new('ShaderNodeOutputMaterial'); e=nt.nodes.new('ShaderNodeEmission'); e.inputs[0].default_value=hexc(col); e.inputs[1].default_value=s
    nt.links.new(e.outputs[0],o.inputs[0]); return m
def hold():
    m=bpy.data.materials.new('hold'); m.use_nodes=True; nt=m.node_tree; nt.nodes.clear()
    o=nt.nodes.new('ShaderNodeOutputMaterial'); h=nt.nodes.new('ShaderNodeHoldout'); nt.links.new(h.outputs[0],o.inputs[0]); return m
MAP={'CUERO NEGRO':pm('skora','#211E1C',0.48,0.35,0,0.12),'Plastico Negro':pm('plastik','#151413',0.6,0),
     'Aluminio galvanizado':pm('alu','#77736C',0.3,0,1),'Aluminio negro':pm('alu2','#2A2826',0.4,0,0.8)}
target={'cushion':'04 Bottom seat','back':'06 Back seat'}.get(mode)
G=em('#E8833A',3.0); Hm=hold()
for o in bpy.data.objects:
    if o.type!='MESH': continue
    for i,slot in enumerate(o.material_slots):
        if mode=='base': slot.material=MAP.get(slot.material.name if slot.material else '',MAP['CUERO NEGRO'])
        else: slot.material=G if o.name==target else Hm
w=bpy.data.worlds.new('w'); sc.world=w; w.use_nodes=True
w.node_tree.nodes['Background'].inputs[0].default_value=hexc('#2A2826'); w.node_tree.nodes['Background'].inputs[1].default_value=0.5
T=Vector(tgt)
def area(loc,size,en,col='#FFF4E8'):
    l=bpy.data.lights.new('a','AREA'); l.energy=en; l.size=size; l.color=hexc(col)[:3]
    o=bpy.data.objects.new('a',l); sc.collection.objects.link(o); o.location=loc
    o.rotation_euler=(T-o.location).to_track_quat('-Z','Y').to_euler()
k=4.2
area((5,4,6),4,600*k/9); area((-5,3,3),5,180*k/9); area((0,-6,5),4,450*k/9,'#E8EEF5'); area((0,0,8),5,200*k/9)
cam=bpy.data.cameras.new('c'); co=bpy.data.objects.new('cam',cam); sc.collection.objects.link(co); sc.camera=co
cam.lens=52; co.location=cam_loc; co.rotation_euler=(T-co.location).to_track_quat('-Z','Y').to_euler()
sc.render.engine='CYCLES'; sc.cycles.device='CPU'; sc.cycles.samples=S; sc.cycles.use_denoising=True
sc.render.film_transparent=True; sc.render.resolution_x=W; sc.render.resolution_y=H; sc.render.resolution_percentage=100

try: sc.render.image_settings.media_type='IMAGE'
except Exception: pass
sc.render.image_settings.file_format='PNG'; sc.render.image_settings.color_mode='RGBA'
sc.view_settings.view_transform='AgX'; sc.view_settings.look='None'
sc.frame_set(1); sc.render.filepath=out; bpy.ops.render.render(write_still=True)
