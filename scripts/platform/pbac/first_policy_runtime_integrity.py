"""Pinned official codec runtime; no arbitrary first-publication classpath."""
import hashlib,os
from pathlib import Path
from atomic_conversion import strict_json

def sha(path):
 h=hashlib.sha256()
 with path.open('rb')as f:
  for chunk in iter(lambda:f.read(1048576),b''):h.update(chunk)
 return h.hexdigest()
def verify_runtime(manifest_path,classpath_path,validation,java):
 manifest_path=Path(manifest_path);classpath_path=Path(classpath_path);java=Path(java)
 for p in (manifest_path,classpath_path):
  if p.is_symlink()or not p.is_file()or p.stat().st_mode&0o077:raise ValueError('Private exact runtime evidence required')
 if sha(manifest_path)!=validation.get('runtimeManifestSha256'):raise ValueError('Reviewed runtime manifest drift')
 manifest=strict_json(manifest_path.read_text());root=manifest_path.parent.resolve(strict=True)
 if any(p.is_symlink()for p in root.rglob('*')):raise ValueError('No symlink in frozen runtime')
 cp=classpath_path.read_text().strip()
 if not cp or '\n'in cp or hashlib.sha256(cp.encode()).hexdigest()!=validation.get('classpathContentSha256')or hashlib.sha256(cp.encode()).hexdigest()!=manifest.get('classpathContentSha256'):raise ValueError('Exact reviewed classpath content required')
 if not classpath_path.resolve().is_relative_to(root):raise ValueError('Classpath evidence must be inside frozen runtime')
 if any(not Path(x).exists()or Path(x).is_symlink()or not Path(x).resolve().is_relative_to(root)for x in cp.split(':')):raise ValueError('Classpath entries must be actual frozen runtime')
 rows=manifest.get('files',[]);seen=set();total=0
 for row in rows:
  relative=row['relativePath'];path=root/relative
  if relative in seen or path.is_symlink()or not path.resolve().is_relative_to(root)or not path.is_file()or sha(path)!=row['sha256']or path.stat().st_size!=row['sizeBytes']:raise ValueError('Exact runtime file set/content required')
  seen.add(relative);total+=path.stat().st_size
 actual={str(p.relative_to(root))for p in root.rglob('*')if p.is_file()and p not in (manifest_path.resolve(),classpath_path.resolve())}
 if actual!=seen or total!=manifest.get('totalBytes')or total>1024**3:raise ValueError('Extra/missing/oversize frozen runtime file')
 if not any(x.endswith('/ValidateFirstPolicyDocument.class')or x=='ValidateFirstPolicyDocument.class'for x in seen):raise ValueError('Official reviewed codec validator class must be frozen')
 if java.is_symlink()or not java.is_file()or not os.access(java,os.X_OK)or str(java.resolve())!=validation.get('javaExecutablePath')or sha(java)!=validation.get('javaExecutableSha256'):raise ValueError('Exact reviewed JDK executable required')
 return cp,str(java.resolve())
