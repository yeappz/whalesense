"""Yeapps Code. Local unsigned Android build and offline JVM integration test."""
import hashlib
import os
from pathlib import Path
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parent
SRC = ROOT/'app'
BUILD = ROOT/'build'
BUILD.mkdir(exist_ok=True)
BT = Path(os.environ['WS_TOOLS'])
KT = Path(os.environ['WS_KT'])
API = Path(os.environ['WS_JAR'])
STD = next(x for x in KT.glob('kotlin-stdlib-*.jar') if x.name[14:15].isdigit())
MODEL = Path(os.environ['WHALESENSE_MODEL_DIR']).resolve()/'EchoNet-WS98.onnx'
DIGEST = '8e5535e871683c4d8d8d1c5768d045f8eaaed9b28ecbc303783f86285a4fa353'


def run(*args):
    subprocess.run(list(map(str,args)),check=True)


def checked(path,digest):
    data = path.read_bytes()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError("Unexpected file checksum for " + path.name)
    return data


def compile_apk():
    if MODEL.resolve().is_relative_to(ROOT.parent):
        raise ValueError('Keep the private model outside the source tree.')
    model = checked(MODEL, DIGEST)
    archive = Path(os.environ['WS_ORT'])
    checked(archive, '04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2')
    lib = BUILD/'ort.jar'
    with zipfile.ZipFile(archive) as aar:
        lib.write_bytes(aar.read('classes.jar'))
    run('java','-Xmx680m','-cp',KT/'*','org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
        '-no-stdlib','-no-reflect','-jvm-target','1.8','-classpath',os.pathsep.join(map(str,[STD,API,lib])),
        '-d',BUILD/'whale.jar',*sorted((SRC/'src').glob('*.kt')))
    run(BT/'aapt2.exe','compile','--dir',SRC/'res','-o',BUILD/'res.zip')
    manifest = BUILD/'AndroidManifest.xml'
    content = (SRC/'AndroidManifest.xml').read_text(encoding='utf8')
    header = (' package="com.whalesense.app" android:versionCode="11" android:versionName="1.10">\n'
              '    <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="37"/>')
    manifest.write_text(content.replace('>',header,1), encoding='utf8', newline='\n')
    run(BT/'aapt2.exe','link','-I',API,'--manifest',manifest,'-o',BUILD/'base.apk',BUILD/'res.zip')
    run('java','-Xmx720m','-cp',BT/'lib/d8.jar','com.android.tools.r8.D8','--release','--min-api','26','--lib',API,
        '--output',BUILD/'dex.zip',BUILD/'whale.jar',STD,lib)
    with zipfile.ZipFile(BUILD/'base.apk','a',zipfile.ZIP_DEFLATED) as apk:
        with zipfile.ZipFile(BUILD/'dex.zip') as dex:
            for n in dex.namelist():
                if n.endswith('.dex'):
                    apk.writestr(n,dex.read(n))
        with zipfile.ZipFile(archive) as aar:
            for arch in ('arm64-v8a','armeabi-v7a','x86_64','x86'):
                for filename in ('libonnxruntime.so','libonnxruntime4j_jni.so'):
                    apk.writestr('lib/'+arch+'/'+filename, aar.read('jni/'+arch+'/'+filename))
        apk.writestr('assets/'+MODEL.name,model)
    run(BT/'zipalign.exe','-P','16','-f','4',BUILD/'base.apk',BUILD/'aligned.apk')
    print('Local APK built with EchoNet WS98',flush=True)


def test():
    desktop = Path(os.environ['WS_ORT_JVM'])
    checked(desktop, '41bb3b51b6a2e489cd39f538d5a1c74e4333845ab1ccad63e752b6f19ebeee45')
    cp = os.pathsep.join(map(str,[STD,BUILD/'whale.jar',desktop]))
    run('java','-Xmx500m','-cp',KT/'*','org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
        '-no-stdlib','-no-reflect','-jvm-target','1.8','-Xfriend-paths='+str(BUILD/'whale.jar'),
        '-classpath',cp,'-d',BUILD/'test.jar',ROOT/'tests/MenuTests.kt')
    run(os.environ.get('WS_TEST_JAVA','java'),'-cp',cp+os.pathsep+str(BUILD/'test.jar'),'com.whalesense.app.MenuTestsKt')


if __name__=='__main__':
    if '--test-only' not in sys.argv:
        compile_apk()
    if '--test' in sys.argv or '--test-only' in sys.argv:
        test()
