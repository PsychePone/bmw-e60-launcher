import bpy, sys, math
from mathutils import Vector, Euler
argv=sys.argv[sys.argv.index('--')+1:] if '--' in sys.argv else []
view=argv[0] if argv else 'top'; W=int(argv[1]); H=int(argv[2]); S=int(argv[3]); out=argv[4]
cut=float(argv[5]) if len(argv)>5 else 0.62
import os; bpy.ops.wm.open_mainfile(filepath=os.path.join(os.path.dirname(os.path.abspath(__file__)),"e60.blend"))
sc=bpy.context.scene
bpy.data.objects['moteur'].hide_render=True
def hexc(h,a=1):
    h=h.lstrip('#'); c=[int(h[i:i+2],16)/255 for i in (0,2,4)]
    return tuple((x/12.92 if x<=0.04045 else ((x+0.055)/1.055)**2.4) for x in c)+(a,)
def mat(name,col,metal=0,rough=0.5,coat=0,alpha=1,trans=0,emis=None):
    m=bpy.data.materials.get(name)
    if not m: return
    m.use_nodes=True; nt=m.node_tree; nt.nodes.clear()
    o=nt.nodes.new('ShaderNodeOutputMaterial'); b=nt.nodes.new('ShaderNodeBsdfPrincipled')
    b.inputs['Base Color'].default_value=hexc(col); b.inputs['Metallic'].default_value=metal
    b.inputs['Roughness'].default_value=rough; b.inputs['Coat Weight'].default_value=coat
    b.inputs['Alpha'].default_value=alpha
    b.inputs['Transmission Weight'].default_value=trans
    if emis: b.inputs['Emission Color'].default_value=hexc(emis); b.inputs['Emission Strength'].default_value=1.5
    nt.links.new(b.outputs[0],o.inputs[0])
PAINT='#3B3835'
for n in ['carosserie','caro','carpaint','CAR_PAINT.002','CARO2.002','porte2']: mat(n,PAINT,0.55,0.32,0.6)
for n in ['verre','verre.003','verre.004']: mat(n,'#141312',0,0.05,0,1)
mat('verre noir','#0E0D0C',0,0.08)
for n in ['noir mat','noir mat.003']: mat(n,'#151413',0,0.7)
for n in ['chrome','chrome.002','Aluminum','Aluminum.001','miroir','retro']: mat(n,'#8C8780',1,0.25)
mat('lumiere blanc','#C9C4BC',0.2,0.2)
mat('beige','#5A554F',0,0.7)  # interior: dark leather
mat('logo','#2A2826',0,0.6); mat('caro','#2A2826',0,0.6)
for n in ['ROUG','BLEU CLAIR','BLEU FONCER']: mat(n,'#2A2826',0,0.6)
mat('pneu jante','#1A1918',0.3,0.5); mat('brembo','#2A2826',0.3,0.5)
for n in ['feu rouge','feux','traits feux']: mat(n,'#5A1F18',0,0.3)
mat('feu orange','#4A3220',0,0.3)
# chassis materials to dark
for n in ['Material.012','Material.003','Material.013']: mat(n,'#151413',0,0.8)
# world
w=bpy.data.worlds.new('w'); sc.world=w; w.use_nodes=True
w.node_tree.nodes['Background'].inputs[0].default_value=hexc('#2A2826'); w.node_tree.nodes['Background'].inputs[1].default_value=0.35
def area(name,loc,rot,size,en,col='#FFF6EC'):
    l=bpy.data.lights.new(name,'AREA'); l.energy=en; l.size=size; l.color=hexc(col)[:3]
    o=bpy.data.objects.new(name,l); sc.collection.objects.link(o); o.location=loc
    o.rotation_euler=rot; return o
def aim(o,t=(0,0,0.35)):
    d=Vector(t)-o.location; o.rotation_euler=d.to_track_quat('-Z','Y').to_euler()
k=area('key',(1.5,-1.5,3),(0,0,0),3,110); aim(k)
f=area('fill',(-2.5,1,1.5),(0,0,0),3,35); aim(f)
r=area('rim',(0,3,1.2),(0,0,0),2,60,'#E8EEF5'); aim(r)
top=area('top',(0,0,4),(0,0,0),4,140)
# shadow catcher
bpy.ops.mesh.primitive_plane_add(size=10,location=(0,0,0.011)); pl=bpy.context.object; pl.is_shadow_catcher=True
cam=bpy.data.cameras.new('c'); co=bpy.data.objects.new('cam',cam); sc.collection.objects.link(co); sc.camera=co
if view=='top':
    cam.type='ORTHO'; cam.ortho_scale=3.0*max(1,H/W) if H>W else 3.0
    cam.ortho_scale=2.95
    co.location=(0,-0.025,5); co.rotation_euler=(0,0,math.pi)
    cam.clip_start=5-cut; cam.clip_end=20
    pl.hide_render=True
    import bmesh
    bpy.data.objects['chassis'].hide_render=True
    for on in ['car']:
        ob=bpy.data.objects[on]; me=ob.data
        bm=bmesh.new(); bm.from_mesh(me)
        mwi=ob.matrix_world.inverted()
        p=mwi@Vector((0,0,cut)); n=(mwi.to_3x3().transposed()@Vector((0,0,1))).normalized()
        geom=bm.verts[:]+bm.edges[:]+bm.faces[:]
        bmesh.ops.bisect_plane(bm,geom=geom,plane_co=p,plane_no=n,clear_outer=True)
        bm.to_mesh(me); bm.free()
    cam.clip_start=0.1
    def mk(name,col,rough=0.6):
        m=bpy.data.materials.new(name); m.use_nodes=True
        b=m.node_tree.nodes['Principled BSDF']; b.inputs['Base Color'].default_value=hexc(col); b.inputs['Roughness'].default_value=rough
        return m
    M_seat=mk('i_seat','#4A4541',0.55); M_dash=mk('i_dash','#1F1D1B',0.7); M_floor=mk('i_floor','#121110',0.9)
    def box(name,cx,cy,z0,z1,w,l,bev,mat,rotx=0):
        bpy.ops.mesh.primitive_cube_add(size=1,location=(cx,cy,(z0+z1)/2))
        o=bpy.context.object; o.name=name; o.scale=(w,l,z1-z0); o.rotation_euler[0]=rotx
        bpy.ops.object.transform_apply(scale=True)
        md=o.modifiers.new('b','BEVEL'); md.width=bev; md.segments=5; md.limit_method='NONE'
        o.data.materials.append(mat)
        for p in o.data.polygons: p.use_smooth=True
        return o
    box('floor',0,0.2,0.18,0.22,0.86,1.4,0.01,M_floor)
    box('dash',0,-0.39,0.30,0.56,0.84,0.16,0.04,M_dash)
    box('console',0,-0.02,0.22,0.38,0.11,0.6,0.03,M_dash)
    for sx in (0.205,-0.205):
        box('cushion',sx,0.02,0.24,0.42,0.28,0.27,0.05,M_seat)
        box('back',sx,0.20,0.30,0.60,0.27,0.09,0.035,M_seat,rotx=0.25)
        box('head',sx,0.255,0.52,0.61,0.15,0.055,0.025,M_seat)
    box('bench',0,0.53,0.24,0.40,0.74,0.30,0.06,M_seat)
    box('benchback',0,0.73,0.30,0.58,0.76,0.10,0.04,M_seat,rotx=0.3)
    for hx in (0.25,0,-0.25): box('rhead',hx,0.78,0.50,0.585,0.12 if hx else 0.10,0.05,0.02,M_seat)
    bpy.ops.mesh.primitive_torus_add(major_radius=0.075,minor_radius=0.014,location=(0.205,-0.255,0.50),rotation=(1.2,0,0))
    sw=bpy.context.object; sw.data.materials.append(M_dash)

else:
    cam.lens=56
    co.location=(3.2,-4.3,1.45); aim(co,(0.12,0.05,0.36))
sc.render.engine='CYCLES'; sc.cycles.device='CPU'; sc.cycles.samples=S; sc.cycles.use_denoising=True
sc.render.film_transparent=True; sc.render.resolution_x=W; sc.render.resolution_y=H; sc.render.resolution_percentage=100
sc.render.image_settings.file_format='PNG'; sc.render.image_settings.color_mode='RGBA'
sc.view_settings.view_transform='AgX'; sc.view_settings.look='AgX - Medium High Contrast' if False else 'None'
sc.render.filepath=out
bpy.ops.render.render(write_still=True)
