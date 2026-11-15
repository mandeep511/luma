import requests
from pathlib import Path
p=Path('app/ml/models/face_accuracy_20261113'); p.mkdir(parents=True,exist_ok=True)
urls={'buffalo_s.onnx':'https://huggingface.co/immich-app/buffalo_s/resolve/main/recognition/model.onnx','buffalo_l.onnx':'https://huggingface.co/immich-app/buffalo_l/resolve/d09715916a0778919a770c343533641e250b8699/recognition/model.onnx','yunet.onnx':'https://huggingface.co/opencv/face_detection_yunet/resolve/main/face_detection_yunet_2023mar.onnx'}
for name in ['obama.jpg','obama2.jpg','obama3.jpg','biden.jpg','obama_partial_face2.jpg']:
 urls[name]='https://raw.githubusercontent.com/ageitgey/face_recognition/master/tests/test_images/'+name
# Reuse an existing file, and publish through a .part so an interrupted run never leaves a truncated
# weight that the next run would accept as complete.
for name,url in urls.items():
 dst=p/name
 if dst.exists(): continue
 part=dst.with_name(name+'.part')
 part.unlink(missing_ok=True)
 with requests.get(url,timeout=240,stream=True) as r:
  r.raise_for_status()
  with part.open('wb') as f:
   for chunk in r.iter_content(1<<20): f.write(chunk)
 part.replace(dst)
 print(name,dst.stat().st_size,flush=True)
