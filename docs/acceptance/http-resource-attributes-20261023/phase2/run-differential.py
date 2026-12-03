from pathlib import Path
import subprocess, hashlib, json
root=Path('/Users/bliu/code/tiny-platform')
base=Path('/tmp/resource-attributes-phase2-differential')
cp=Path('/tmp/resource-attributes-phase2-before/classpath.txt').read_text().strip()
old=base/'oldsrc'; old.mkdir(exist_ok=True)
new=base/'newsrc'; new.mkdir(exist_ok=True)
files=[]; hashes={}
for source,dest,prefix in [(Path('/tmp/resource-attributes-phase2-before/pbac'),old,'before'),(root/'tiny-access-control-web/src/main/java/com/tiny/platform/accesscontrol/adapter/web/pbac',new,'after')]:
 for f in source.glob('*.java'):
  if f.name.endswith('ExceptionHandler.java'): continue
  text=f.read_text()
  hashes[prefix+'/'+f.name]=hashlib.sha256(text.encode()).hexdigest()
  if prefix=='before': text=text.replace('com.tiny.platform.accesscontrol.adapter.web.pbac','snapshot.oldpbac')
  target=dest/f.name; target.write_text(text); files.append(str(target))
classes=base/'classes';classes.mkdir(exist_ok=True)
jdk='/Users/bliu/software/java/jdk-21.0.5.jdk/Contents/Home/bin/'
subprocess.run([jdk+'javac','-cp',cp,'-d',str(classes),*files,str(base/'ResourceConversionDiff.java')],check=True)
run=subprocess.run([jdk+'java','-Xmx512m','-cp',str(classes)+':'+cp,'ResourceConversionDiff'],text=True,capture_output=True)
(base/'result.txt').write_text(run.stdout+run.stderr)
print(run.stdout[-6000:]);print(run.stderr[-1000:])
if run.returncode: raise SystemExit(run.returncode)
data=json.loads(run.stdout.strip().splitlines()[-1]);data['sourceSha256']=hashes
data['harnessSha256']=hashlib.sha256((base/'ResourceConversionDiff.java').read_bytes()).hexdigest()
(base/'result.json').write_text(json.dumps(data,ensure_ascii=False,indent=2)+'\n')
