import math
C=dict(h=1.05,width=1.846,over=1.11,fish=310.0,fpx=360.0,fpy=255.0,fpitch=39.7,yaw=-6.6,roll=1.3,camz=0.07)
TX,TY,TW,TH=416,0,864,480; FW,FH=720,480
def rot():
    p=math.radians(-C['fpitch']); rl=math.radians(C['roll']); yw=math.radians(C['yaw'])
    rx=[[1,0,0],[0,math.cos(p),-math.sin(p)],[0,math.sin(p),math.cos(p)]]
    rz=[[math.cos(rl),-math.sin(rl),0],[math.sin(rl),math.cos(rl),0],[0,0,1]]
    ry=[[math.cos(yw),0,math.sin(yw)],[0,1,0],[-math.sin(yw),0,math.cos(yw)]]
    mul=lambda a,b:[[sum(a[i][k]*b[k][j] for k in range(3)) for j in range(3)] for i in range(3)]
    return mul(mul(ry,rx),rz)
R=rot()
def proj(x,z):  # z: behind camera
    wy=C['h']; c=[sum(R[k][i]*v for k,v in enumerate((x,wy,z))) for i in range(3)]
    n=math.sqrt(sum(t*t for t in c)); th=math.acos(c[2]/n); ph=math.atan2(c[1],c[0]); rr=C['fish']*th
    u=C['fpx']+rr*math.cos(ph)/0.8889; v=C['fpy']+rr*math.sin(ph)
    return TX+u/FW*TW, TY+v/FH*TH
def back(X,Y):
    u=(X-TX)/TW*FW; v=(Y-TY)/TH*FH
    du=(u-C['fpx'])*0.8889; dv=v-C['fpy']; rr=math.hypot(du,dv); th=rr/C['fish']; ph=math.atan2(dv,du)
    c=(math.sin(th)*math.cos(ph),math.sin(th)*math.sin(ph),math.cos(th))
    w=[sum(R[i][k]*c[k] for k in range(3)) for i in range(3)]
    t=C['h']/w[1]; return t*w[0], t*w[2]
half=C['width']/2; zc=lambda s: s+C['camz']  # z behind camera for s m behind bumper (approx: over cancels)
for s in (0.5,1.0,3.0):
    print('overlay s=%.1f'%s, ['(%d,%d)'%proj(x,zc(s)) for x in (-half,half)])
for name,pts in (('lewa',[(600,330),(650,270),(700,215),(760,150),(805,105)]),('prawa',[(1210,380),(1150,300),(1100,240),(1040,170),(980,110)]),('poprzeczna',[(620,350),(800,358),(1000,368),(1150,375)])):
    print(name,['x=%.2f z=%.2f'%back(*p) for p in pts])
