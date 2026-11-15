"""Compare publisher-labeled test portraits; cosine thresholding is not cluster evaluation."""
from pathlib import Path
import hashlib, itertools, json
import cv2
import numpy as np
import onnxruntime as ort

CACHE=Path(__file__).resolve().parents[2]/'models'/'face_accuracy_20261113'
items={'obama.jpg':'obama','obama2.jpg':'obama','obama3.jpg':'obama','biden.jpg':'biden','obama_partial_face2.jpg':'obama'}
target=np.array([[38.2946,51.6963],[73.5318,51.5014],[56.0252,71.7366],[41.5493,92.3655],[70.7299,92.2041]],dtype=np.float32)
det=cv2.FaceDetectorYN.create(str(CACHE/'yunet.onnx'),'',(320,320),0.7,0.3,5000)
crops={}; images={}
for filename,label in items.items():
 p=CACHE/filename; im=cv2.imread(str(p)); h,w=im.shape[:2]; scale=min(1,1280/max(h,w)); im=cv2.resize(im,(round(w*scale),round(h*scale))) if scale<1 else im
 det.setInputSize((im.shape[1],im.shape[0])); _,faces=det.detect(im)
 images[filename]={'label':label,'sha256':hashlib.sha256(p.read_bytes()).hexdigest(),'source_shape':[w,h],'detected':0 if faces is None else len(faces)}
 if faces is None: continue
 face=max(faces,key=lambda f:f[2]*f[3]); images[filename]['selected_box_xywh']=[round(float(v),2) for v in face[:4]]
 mat,_=cv2.estimateAffinePartial2D(face[4:14].reshape(5,2),target,method=cv2.LMEDS)
 crops[filename]=cv2.cvtColor(cv2.warpAffine(im,mat,(112,112)),cv2.COLOR_BGR2RGB)
results={'detector_sha256':hashlib.sha256((CACHE/'yunet.onnx').read_bytes()).hexdigest(),'sample_source_base':'https://raw.githubusercontent.com/ageitgey/face_recognition/master/tests/test_images/','label_source':'https://github.com/ageitgey/face_recognition/blob/master/tests/test_face_recognition.py','images':images,'models':{}}
for model in ['buffalo_s','buffalo_l']:
 p=CACHE/(model+'.onnx'); sess=ort.InferenceSession(str(p),providers=['CPUExecutionProvider']); key=sess.get_inputs()[0].name; vectors={}
 for name,im in crops.items():
  x=((im.astype(np.float32)-127.5)/127.5).transpose(2,0,1)[None]; v=sess.run(None,{key:x})[0].reshape(-1); vectors[name]=v/np.linalg.norm(v)
 pairs=[]
 for a,b in itertools.combinations(vectors,2):
  sim=float(vectors[a]@vectors[b]); same=items[a]==items[b]; pairs.append({'a':a,'b':b,'same_identity':same,'cosine':round(sim,6),'match_0.57':sim>=.57,'match_0.66':sim>=.66})
 results['models'][model]={'sha256':hashlib.sha256(p.read_bytes()).hexdigest(),'pairs':pairs}
print(json.dumps(results,indent=2))

