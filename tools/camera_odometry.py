import cv2, numpy as np, glob, os
S=0.8889; f,cx,cy=310,360,255; import sys
pitch,yaw,roll=np.radians([-float(sys.argv[2]),float(sys.argv[1]),1.3])
def R(p,r,y):
    cp,sp,cr,sr,c_,s_=np.cos(p),np.sin(p),np.cos(r),np.sin(r),np.cos(y),np.sin(y)
    return np.array([[c_,0,s_],[0,1,0],[-s_,0,c_]])@np.array([[1,0,0],[0,cp,-sp],[0,sp,cp]])@np.array([[cr,-sr,0],[sr,cr,0],[0,0,1]])
Rm=R(pitch,roll,yaw)
def ground(u,v):   # h = 1
    x=(u-cx)*S; y=v-cy; r=np.hypot(x,y); th=r/f; ph=np.arctan2(y,x)
    w=Rm@np.array([np.sin(th)*np.cos(ph), np.sin(th)*np.sin(ph), np.cos(th)])
    if w[1] < 0.15: return None
    t=1.0/w[1]; return np.array([t*w[0], t*w[2]])
fs=sorted(glob.glob(r'CAM\jazda*.png'.replace('CAM', os.environ['CAMDIR'])), key=lambda p:int(os.path.basename(p).split('_')[0][5:]))
orb=cv2.ORB_create(3000); bf=cv2.BFMatcher(cv2.NORM_HAMMING, crossCheck=True)
mask=np.zeros((480,720),np.uint8); mask[150:440,:]=255
pairs=[(0,3),(1,3),(0,2),(0,4)]
tot_ang=0
for a_,b_ in pairs:
  prev=None
  for i,p in [(a_,fs[a_]),(b_,fs[b_])]:
      g=cv2.cvtColor(cv2.imread(p),cv2.COLOR_BGR2GRAY); kp,des=orb.detectAndCompute(g,mask)
      if prev is not None:
          kp0,des0=prev; m=bf.match(des0,des)
          A=[];B=[]
          for mm in m:
              a=ground(*kp0[mm.queryIdx].pt); b=ground(*kp[mm.trainIdx].pt)
              if a is not None and b is not None and np.hypot(*a)<6 and np.hypot(*b)<6: A.append(a); B.append(b)
          A=np.float32(A); B=np.float32(B)
          if len(A)>=8:
              M,inl=cv2.estimateAffinePartial2D(A,B,method=cv2.RANSAC,ransacReprojThreshold=0.05)
              if M is not None:
                  sc=np.hypot(M[0,0],M[1,0]); ang=np.degrees(np.arctan2(M[1,0],M[0,0])); T=M[:,2]
                  Rot=M[:,:2]/sc
                  try: c=np.linalg.solve(np.eye(2)-Rot, T)
                  except Exception: c=[np.nan,np.nan]
                  n=int(inl.sum())
                  if abs(ang)>0.5: tot_ang+=ang
                  print('%d->%d: dopas %d/%d, skala %.3f, obrót %.1f°, przes. (%.2f, %.2f) h, środek obrotu X=%.2f h, Z=%.2f h'%(a_,b_,n,len(A),sc,ang,T[0],T[1],c[0],c[1]))
      prev=(kp,des)
  
