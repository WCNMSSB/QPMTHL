"""Build the in-process Android transport bridge, then adapt the original PvrSwift DEX."""
from pathlib import Path
import sys,os,hashlib,tempfile,zipfile,subprocess,shutil
ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'connect'))
from build import classpath,ANDROID,R8
def run(*args):subprocess.run(args,check=True)
def build(apk,out):
    with zipfile.ZipFile(apk) as z:original=z.read('classes.dex')
    if hashlib.sha256(original).hexdigest()!='cc18b4f4ee374ddfe82543b3c073ee7dd96abdb2fe5e502210a1ee97a6eb0e66':
        raise ValueError('Expected PvrSwift 2.0.5')
    cp=classpath()
    with tempfile.TemporaryDirectory() as d:
        p=Path(d)
        (p/'original.dex').write_bytes(original)
        (p/'dex').mkdir()
        (p/'bridge').mkdir()
        run('javac','-cp',cp,'-d',p,*sorted((ROOT/'swift').glob('PatchSwift*.java')))
        # Signatures only. The actual implementations stay in the original DEX.
        run('javac','--release','8','-d',p/'api',*sorted((ROOT/'swift/compile-only').rglob('*.java')))
        run('javac','--release','8','-encoding','UTF-8','-cp',str(ANDROID)+os.pathsep+str(p/'api'),'-d',p/'bridge',
            *sorted((ROOT/'swift/src').rglob('*.java')))
        run('java','-cp',R8,'com.android.tools.r8.D8','--release','--min-api','29','--lib',ANDROID,
            '--classpath',p/'api','--output',p/'dex',*sorted((p/'bridge').rglob('*.class')))
        run('java','-Xmx768m','-cp',cp+os.pathsep+d,'PatchSwift',p/'original.dex',p/'classes.dex',p/'dex/classes.dex')
        out.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(p/'classes.dex',out/'classes.dex')
        shutil.copyfile(p/'dex/classes.dex',out/'classes2.dex')
if __name__=='__main__':build(Path(sys.argv[1]),Path(sys.argv[2]))
