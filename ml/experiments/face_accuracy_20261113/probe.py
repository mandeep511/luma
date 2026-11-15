"""Local consistency probe; one public image is not an identity benchmark."""
import hashlib, json, time
from pathlib import Path
import cv2
import numpy as np
import onnxruntime as ort
from skimage import data

ROOT = Path(__file__).resolve().parent
rgb = data.astronaut()
bgr = cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR)
detector = cv2.FaceDetectorYN.create(str(ROOT/'yunet.onnx'), '', (rgb.shape[1],rgb.shape[0]), 0.7, 0.3, 5000)
_, faces = detector.detect(bgr)
if faces is None: raise RuntimeError('No face detected')
f = max(faces,key=lambda x:x[2]*x[3])
landmarks = f[4:14].reshape(5,2)
target = np.array([[38.2946,51.6963],[73.5318,51.5014],[56.0252,71.7366],[41.5493,92.3655],[70.7299,92.2041]], dtype=np.float32)
mat,_ = cv2.estimateAffinePartial2D(landmarks,target,method=cv2.LMEDS)
crop = cv2.warpAffine(rgb,mat,(112,112),borderValue=0)
variants={'reference':crop, 'horizontal_flip':cv2.flip(crop,1), 'blur_5x5':cv2.GaussianBlur(crop,(5,5),1.0), 'channel_swap':crop[:,:,::-1].copy(), 'shift_3px':cv2.warpAffine(crop,np.float32([[1,0,3],[0,1,0]]),(112,112))}
results={'sample':'skimage.data.astronaut; NASA Eileen Collins; one face; no identity labels','face_box_xywh':[round(float(x),2) for x in f[:4]],'detector_sha256':hashlib.sha256((ROOT/'yunet.onnx').read_bytes()).hexdigest(),'models':{}}
for name in ['buffalo_s','buffalo_l']:
 p=ROOT/(name+'.onnx');
 if not p.exists(): continue
 sess=ort.InferenceSession(str(p),providers=['CPUExecutionProvider']); inp=sess.get_inputs()[0]
 def infer(im):
  x=((im.astype(np.float32)-127.5)/127.5).transpose(2,0,1)[None]
  v=sess.run(None,{inp.name:x})[0].reshape(-1); return v/np.linalg.norm(v)
 t=time.perf_counter(); vectors={k:infer(v) for k,v in variants.items()}; elapsed=time.perf_counter()-t
 results['models'][name]={'sha256':hashlib.sha256(p.read_bytes()).hexdigest(),'input_shape':inp.shape,'dimensions':len(vectors['reference']),'finite':bool(all(np.isfinite(v).all() for v in vectors.values())),'cosine_to_reference':{k:round(float(vectors['reference']@v),6) for k,v in vectors.items()},'five_inferences_seconds_including_first':round(elapsed,3)}
print(json.dumps(results,indent=2))

