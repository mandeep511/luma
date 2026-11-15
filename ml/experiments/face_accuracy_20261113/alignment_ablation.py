"""Desktop approximation of app 640 detection -> 112 alignment; not Android pixel parity."""
from pathlib import Path
import hashlib,itertools,json
import cv2,numpy as np,onnxruntime as ort
from skimage.transform import SimilarityTransform
P=Path(__file__).resolve().parents[2]/'models'/'face_accuracy_20261113'
NAMES=['obama.jpg','obama2.jpg','obama3.jpg','biden.jpg']
T=np.array([[38.2946,51.6963],[73.5318,51.5014],[56.0252,71.7366],[41.5493,92.3655],[70.7299,92.2041]],np.float64)
def resize_cap(im,cap):
 h,w=im.shape[:2]; k=min(1.,cap/max(h,w)); return cv2.resize(im,(round(w*k),round(h*k)),interpolation=cv2.INTER_LINEAR) if k<1 else im.copy()
def similarity(src):
 src=src.astype(np.float64); s=src.mean(0); d=T.mean(0); p=src-s; q=T-d
 den=(p*p).sum(); a=(p*q).sum()/den; b=(p[:,0]*q[:,1]-p[:,1]*q[:,0]).sum()/den
 return np.array([[a,-b,d[0]-a*s[0]+b*s[1]],[b,a,d[1]-b*s[0]-a*s[1]]],np.float64)
def detect_and_crop(im, mode):
 detect=resize_cap(im,1280); embed=resize_cap(im,1600); h,w=detect.shape[:2]; eh,ew=embed.shape[:2]
 if mode=='letterbox':
  s=640/max(w,h); nw,nh=round(w*s),round(h*s); px=(640-nw)//2; py=(640-nh)//2
  src=np.full((640,640,3),114,np.uint8); src[py:py+nh,px:px+nw]=cv2.resize(detect,(nw,nh)); sx=nw/w; sy=nh/h
 else:
  src=cv2.resize(detect,(640,640)); px=py=0; sx=640/w; sy=640/h
 detector=cv2.FaceDetectorYN.create(str(P/'yunet.onnx'),'',(640,640),0.6,0.3,5000); _,faces=detector.detect(src)
 if faces is None: return None,None
 f=max(faces,key=lambda x:x[2]*x[3]); pts=f[4:14].reshape(5,2).astype(np.float64); pts[:,0]=(pts[:,0]-px)/sx/w*ew; pts[:,1]=(pts[:,1]-py)/sy/h*eh
 return embed,pts
def align(im,pts,swap=False,shift=0):
 pts=pts[[1,0,2,4,3]] if swap else pts
 m=similarity(pts); m[:,2]+=shift
 return cv2.warpAffine(im,m,(112,112),flags=cv2.INTER_LINEAR),m
assets={name:cv2.imread(str(P/name)) for name in NAMES}; sess=ort.InferenceSession(str(P/'buffalo_l.onnx'),providers=['CPUExecutionProvider']); key=sess.get_inputs()[0].name
R={'description':'buffalo_l desktop approximation; pairwise, two identities, no Android parity','data':{},'conditions':{},'matrix_reference_max_abs':0.0}
for mode in ['stretch','letterbox']:
 for name,im in assets.items():
  image,pts=detect_and_crop(im,mode); R['data'].setdefault(name,{})[mode]={'found':pts is not None}
  if pts is None: continue
  ref=SimilarityTransform(); ref.estimate(pts,T); m=similarity(pts); R['matrix_reference_max_abs']=max(R['matrix_reference_max_abs'],float(np.max(np.abs(m-ref.params[:2]))))
  for cond in ['normal','swap_landmarks','bgr','half_pixel']:
   crop,m=align(image,pts,swap=cond=='swap_landmarks',shift=.5 if cond=='half_pixel' else 0)
   rgb=crop if cond=='bgr' else cv2.cvtColor(crop,cv2.COLOR_BGR2RGB)
   x=((rgb.astype(np.float32)-127.5)/127.5).transpose(2,0,1)[None]; v=sess.run(None,{key:x})[0].ravel(); v=v/np.linalg.norm(v)
   R['conditions'].setdefault(mode+'_'+cond,{})[name]=v
for cond, vectors in list(R['conditions'].items()):
 pairs=[]
 for a,b in itertools.combinations(vectors,2):
  sim=float(vectors[a]@vectors[b]); pairs.append({'a':a,'b':b,'same':a!='biden.jpg' and b!='biden.jpg','cosine':round(sim,6)})
 R['conditions'][cond]=pairs
R['artifacts']={n:hashlib.sha256((P/n).read_bytes()).hexdigest() for n in ['yunet.onnx','buffalo_l.onnx',*NAMES]}
print(json.dumps(R,indent=2))
