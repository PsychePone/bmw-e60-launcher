import sys, numpy as np
from scipy.optimize import least_squares
from PIL import Image, ImageDraw
S = 0.8889  # piksel 720x480 -> 4:3 (poziomo węższy)
bumper = [(60,397),(120,417),(180,430),(240,442),(300,450),(360,455),(420,457),(480,459),(540,459),(600,455),(660,451)]
verts = [[(440,3),(433,85)], [(502,7),(486,100)], [(562,20),(543,117)], [(610,20),(603,83)], [(685,63),(675,140)]]
def R(p, r, y):
    cp,sp,cr,sr,cy_,sy = np.cos(p),np.sin(p),np.cos(r),np.sin(r),np.cos(y),np.sin(y)
    Rx = np.array([[1,0,0],[0,cp,-sp],[0,sp,cp]]); Rz = np.array([[cr,-sr,0],[sr,cr,0],[0,0,1]]); Ry = np.array([[cy_,0,sy],[0,1,0],[-sy,0,cy_]])
    return Ry @ Rx @ Rz   # kamera -> świat (X prawo, Y w dół, Z do tyłu auta)
def ray(u, v, f, cx, cy, Rm):
    x = (u-cx)*S; y = v-cy; r = np.hypot(x,y); th = r/f; ph = np.arctan2(y,x)
    c = np.array([np.sin(th)*np.cos(ph), np.sin(th)*np.sin(ph), np.cos(th)])
    return Rm @ c
ground = [[(180,320),(230,240),(270,185),(300,150)], [(615,415),(600,380),(580,340),(560,300),(540,260),(520,220),(500,180),(480,140)]]
def res(q):
    f, cx, cy, p, rl, yw, al = q
    Rm = R(p, rl, yw); out = []
    for u,v in bumper:
        w = ray(u,v,f,cx,cy,Rm); out.append((np.arctan2(w[1], w[2]) - al)*3)
    for ln in verts:
        az = [np.arctan2(*ray(u,v,f,cx,cy,Rm)[[0,2]]) for u,v in ln]
        out.append(az[0]-az[1])
    for ln in ground:
        a = [np.arctan2(*ray(u,v,f,cx,cy,Rm)[[0,1]]) for u,v in ln]
        out += [(x-np.mean(a))*2 for x in a]
    out += [(f-250)/200, (cx-360)/150, (cy-240)/150]   # słabe założenia wstępne
    return np.array(out)
best=None
for f0 in (200,250,300):
  for p0 in (-0.4,-0.7,-1.0):
    q0=[f0,360,240,p0,0,0,0.8]
    s=least_squares(res,q0,bounds=([120,200,120,-1.5,-0.5,-0.5,0.05],[600,520,360,0.0,0.5,0.5,1.55]))
    if best is None or s.cost<best.cost: best=s
f,cx,cy,p,rl,yw,al = best.x
print('f=%.0f cx=%.0f cy=%.0f pochylenie=%.1f° obrót=%.1f° skręt=%.1f° zderzak α=%.1f° koszt=%.4f'%(f,cx,cy,np.degrees(p),np.degrees(rl),np.degrees(yw),np.degrees(al),best.cost))
print('hFOV ≈ %.0f°'%np.degrees(2*360*S/f))
Rm = R(p,rl,yw)
def proj(P):
    c = Rm.T @ np.asarray(P,float); n=np.linalg.norm(c); th=np.arccos(c[2]/n); ph=np.arctan2(c[1],c[0]); r=f*th
    return (cx + r*np.cos(ph)/S, cy + r*np.sin(ph))
rat = [np.mean([ray(u,v,f,cx,cy,Rm)[0]/ray(u,v,f,cx,cy,Rm)[1] for u,v in ln]) for ln in ground]
print('linie w śniegu: X/h = %.3f, %.3f'%tuple(rat))
h = 1.85/(rat[1]-rat[0]) if sys.argv[2]=='auto' else float(sys.argv[2])
print('środek między liniami: %.2f m od osi kamery'%((rat[0]+rat[1])/2*h))
hb = 0.62
Zb = (h-hb)/np.tan(al)
print('h=%.2f m  zderzak %.2f m za kamerą'%(h,Zb))
im = Image.open(sys.argv[1]).convert('RGB'); dr = ImageDraw.Draw(im)
W2 = 0.92
cols = {0.5:(255,60,60),1:(255,200,0),2:(80,220,80),3:(80,160,255)}
for D,c in cols.items():
    pts=[proj((x, h, Zb+D)) for x in np.linspace(-W2,W2,25)]
    dr.line(pts, fill=c, width=3); dr.text((pts[-1][0]+4,pts[-1][1]-6), f'{D} m', fill=c)
for x in (-W2,W2):
    pts=[proj((x,h,Zb+D)) for D in np.linspace(0.2,3.5,30)]
    dr.line(pts, fill=(255,255,255), width=2)
pb=[proj((x, h-hb, Zb)) for x in np.linspace(-0.9,0.9,25)]
dr.line(pb, fill=(255,0,255), width=1)
im.save(sys.argv[3])


