from pathlib import Path
import subprocess,hashlib,json
root=Path('/Users/bliu/code/tiny-platform')
snap=Path('/tmp/resource-attributes-phase3-links')
cp=Path('/tmp/resource-attributes-phase2-before/classpath.txt').read_text().strip()
jdk='/Users/bliu/software/java/jdk-21.0.5.jdk/Contents/Home/bin/'
base=root/'tiny-access-control-web/src/main/java/com/tiny/platform/accesscontrol/adapter/web/pbac'
files=[base/'ApiResourceDeclarations.java',base/'CoreApiResourceDeclarations.java']
for command in [[jdk+'javac','-cp',cp,'-d',str(snap),*map(str,files)]]:
 result=subprocess.run(command,capture_output=True,text=True)
 if result.returncode:
  print(result.stderr[:3000]);raise SystemExit(result.returncode)
after=subprocess.run([jdk+'java','-cp',str(snap)+':'+cp,'RouteSnapshot'],capture_output=True,text=True)
if after.returncode:
 print(after.stderr[:3000]);raise SystemExit(after.returncode)
(snap/'routes-after.tsv').write_text(after.stdout)
before=(snap/'routes-before.tsv').read_text()
links=subprocess.run([jdk+'java','-cp',str(snap)+':'+cp,'Links'],capture_output=True,text=True)
if links.returncode:
 print(links.stderr[:3000]);raise SystemExit(links.returncode)
(snap/'after-links.txt').write_text(links.stdout)
report={'routes':len(before.splitlines()),'allRouteFieldsAndOrderEqual':before==after.stdout,'sha256':hashlib.sha256(after.stdout.encode()).hexdigest(),'samePointArgumentsRemoved':300,'linkageUnchanged':(snap/'before-links.txt').read_text()==links.stdout,'sourceSha256':{str(f.relative_to(root)):hashlib.sha256(f.read_bytes()).hexdigest() for f in files}}
(snap/'route-differential.json').write_text(json.dumps(report,indent=2)+'\n')
print(json.dumps(report,indent=2))
if not report['allRouteFieldsAndOrderEqual'] or not report['linkageUnchanged']:raise SystemExit(1)
