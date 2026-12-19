"""Build the independent Marco Movie native preview using an existing Android SDK."""
from pathlib import Path
import hashlib, json, os, re, subprocess, zipfile, urllib.request
import xml.etree.ElementTree as ET
from build_catpaw_android import build as build_catpaw, assets_for_package
from build_python_android import build as build_python_android
from build_quickjs_deadline import build as build_quickjs_deadline
from android_package_names import package_name, compatibility_alias

def _get_short(text):
    import ctypes
    GetShortPathNameW = ctypes.windll.kernel32.GetShortPathNameW
    need = GetShortPathNameW(text, None, 0)
    if need <= 0:
        return text
    buf = ctypes.create_unicode_buffer(need)
    if GetShortPathNameW(text, buf, need) <= 0:
        return text
    return buf.value or text

def win_short(path):
    """aapt2 fails on non-ASCII Windows paths. Only shorten when needed; keep ASCII names intact."""
    text = str(path)
    if os.name != 'nt':
        return text
    try:
        if text.isascii():
            return text
        p = Path(text)
        if p.exists():
            return _get_short(str(p))
        parent = p.parent
        while str(parent) not in ('', p.anchor) and not parent.exists():
            parent = parent.parent
        if parent.exists():
            return str(Path(_get_short(str(parent))) / p.relative_to(parent))
        return text
    except Exception:
        return text

# Keep ROOT on an ASCII 8.3 path so child paths (dep-res-*.zip etc.) stay ASCII-safe.
_ROOT_REAL = Path(__file__).resolve().parents[1]
ROOT = Path(win_short(_ROOT_REAL))
SRC = ROOT / 'android/src/main'
BUILD = ROOT / 'android/build'
DIST = ROOT / 'dist'
JDK = Path(os.environ.get('MARCOMOVIE_JDK', os.environ.get('JAVA_HOME', 'missing-jdk')))
SDK = Path(os.environ.get('MARCOMOVIE_BUILD_TOOLS', 'missing-build-tools'))
ANDROID = Path(os.environ.get('MARCOMOVIE_ANDROID_JAR', str(ROOT/'tools/android-35/android.jar')))
ENV = dict(os.environ, JAVA_HOME=str(JDK), PATH=str(JDK/'bin')+os.pathsep+os.environ.get('PATH',''))
# Development default only. A release key must supply its own password through
# MARCOMOVIE_KEY_PASSWORD; an externally provided value is never overridden.
ENV.setdefault('MARCOMOVIE_KEY_PASSWORD', 'android')

def exe(parent,name):
    return parent / (name + ('.exe' if os.name=='nt' else ''))

def run(*args, capture=False):
    cmd = []
    for x in args:
        s = str(x)
        if s.startswith('@'):
            cmd.append('@' + win_short(s[1:]))
        else:
            cmd.append(win_short(s) if (os.sep in s or (os.altsep and os.altsep in s)) else s)
    r = subprocess.run(cmd, cwd=str(ROOT), env=ENV, check=True, text=True,
                       encoding='utf-8', errors='replace', stdout=subprocess.PIPE if capture else None,
                       stderr=subprocess.STDOUT if capture else None)
    return r.stdout if capture else None

def main():
    from prepare_python_html import verify as verify_python_html
    verify_python_html()
    from prepare_python_modules import verify as verify_python_modules
    verify_python_modules()
    if 'MARCOMOVIE_ANDROID_JAR' not in os.environ:
        from prepare_android_platform import prepare
        prepare()
    dependencies=[];native_files={};native_files_mobile={};resource_dirs=[];packages=[]
    items=json.loads((ROOT/'android/dependencies.json').read_text(encoding='utf-8'))
    for filename in ('media-dependencies.json','torrent-dependencies.json','decoder-dependencies.json'):
        manifest=ROOT/'android'/filename
        if manifest.exists():items+=json.loads(manifest.read_text(encoding='utf-8'))
    for item in items:
        jar=ROOT/'tools/java-dependencies'/item['url'].rsplit('/',1)[1];jar.parent.mkdir(parents=True,exist_ok=True)
        if not jar.exists():jar.write_bytes(urllib.request.urlopen(item['url'],timeout=30).read())
        if hashlib.sha256(jar.read_bytes()).hexdigest()!=item['sha256']:raise RuntimeError('Dependency digest mismatch: '+item['name'])
        if jar.suffix=='.aar':
            unpack=BUILD/'aar'/jar.stem;unpack.mkdir(parents=True,exist_ok=True)
            with zipfile.ZipFile(jar) as z:
                classes=unpack/'classes.jar';classes.write_bytes(z.read('classes.jar'));dependencies.append(classes)
                manifest=ET.fromstring(z.read('AndroidManifest.xml'))
                package=manifest.get('package')
                if package:packages.append(package)
                has_arm64=any(n.startswith('jni/arm64-v8a/') and n.endswith('.so') for n in z.namelist())
                for name in z.namelist():
                    if name.startswith('jni/armeabi-v7a/') and name.endswith('.so'):
                        native_files['lib/'+name[4:]]=z.read(name)
                        if has_arm64:native_files_mobile['lib/'+name[4:]]=z.read(name)
                    if name.startswith('jni/arm64-v8a/') and name.endswith('.so'):
                        native_files_mobile['lib/'+name[4:]]=z.read(name)
                    if name.startswith('res/') and not name.endswith('/'):
                        target=(unpack/name).resolve()
                        if not target.is_relative_to(unpack.resolve()):raise RuntimeError('Invalid AAR resource path')
                        target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(z.read(name))
                if (unpack/'res').exists():resource_dirs.append(unpack/'res')
        else:
            if item.get('java_classes',True):dependencies.append(jar)
            if item.get('native_members'):
                with zipfile.ZipFile(jar) as z:
                    for name in item['native_members']:
                        if not (name.startswith('lib/armeabi-v7a/') or name.startswith('lib/arm64-v8a/')) or not name.endswith('.so'):
                            raise RuntimeError('Unexpected native dependency member')
                        data=z.read(name)
                        if name.startswith('lib/armeabi-v7a/'):
                            native_files[name]=data
                            native_files_mobile[name]=data
                        elif name.startswith('lib/arm64-v8a/'):
                            native_files_mobile[name]=data
    deadline_files = build_quickjs_deadline()
    native_files.update({k:v for k,v in deadline_files.items() if k.startswith('lib/armeabi-v7a/')})
    native_files_mobile.update({k:v for k,v in deadline_files.items() if k.startswith(('lib/armeabi-v7a/','lib/arm64-v8a/'))})
    catpaw_files, catpaw_assets = build_catpaw()
    native_files.update({k:v for k,v in catpaw_files.items() if k.startswith('lib/armeabi-v7a/')})
    native_files_mobile.update(catpaw_files)
    catpaw_tv_assets = assets_for_package(catpaw_assets, native_files, BUILD/'catpaw/assets-tv')
    catpaw_mobile_assets = assets_for_package(catpaw_assets, native_files_mobile, BUILD/'catpaw/assets-mobile')
    python_tv_libs, python_mobile_libs, python_tv_assets, python_mobile_assets = build_python_android()
    native_files.update(python_tv_libs)
    native_files_mobile.update(python_mobile_libs)
    ui_spec_assets = BUILD / 'ui-spec-assets'
    badge_rules_src = ROOT / 'shared/ui-spec/badge-rules.json'
    if badge_rules_src.exists():
        (ui_spec_assets / 'ui-spec').mkdir(parents=True, exist_ok=True)
        (ui_spec_assets / 'ui-spec/badge-rules.json').write_bytes(badge_rules_src.read_bytes())
    ui_spec_asset_args = ['-A', ui_spec_assets] if (ui_spec_assets / 'ui-spec/badge-rules.json').exists() else []
    for p in (exe(JDK/'bin','java'), exe(SDK,'aapt2'), ANDROID):
        if not p.exists(): raise RuntimeError(f'Required existing tool missing: {p}')
    for folder in (BUILD, BUILD/'classes', BUILD/'dex', DIST): folder.mkdir(parents=True, exist_ok=True)
    boundary = BUILD.resolve()
    for folder, pattern in ((BUILD/'classes','*.class'),(BUILD/'dex','*.dex')):
        for old in folder.rglob(pattern):
            if not old.resolve().is_relative_to(boundary): raise RuntimeError('Generated output leaves build directory')
            old.unlink()
    run(exe(SDK,'aapt2'),'compile','--dir',SRC/'res','-o',BUILD/'resources.zip')
    overlays=[]
    for i,folder in enumerate(resource_dirs):
        resource=BUILD/f'dep-res-{i}.zip'
        run(exe(SDK,'aapt2'),'compile','--dir',folder,'-o',resource)
        # Skip empty/broken compile zips (aapt2 link rejects tiny PK stubs).
        if resource.exists() and resource.stat().st_size >= 512:
            overlays+=['-R',resource]
    generated=BUILD/'generated';generated.mkdir(exist_ok=True)
    for old in generated.rglob('*.java'):old.unlink()
    extra=['--extra-packages',':'.join(sorted(set(packages)))] if packages else []
    run(exe(SDK,'aapt2'),'link','-o',BUILD/'resources.apk','--manifest',SRC/'AndroidManifest.xml','-I',ANDROID,'-A',SRC/'assets','-A',catpaw_tv_assets,'-A',python_tv_assets,*ui_spec_asset_args,'--java',generated,'--auto-add-overlay',*extra,*overlays,'-R',BUILD/'resources.zip')
    sources=sorted((SRC/'java').rglob('*.java'))+sorted((ROOT/'shared/java').rglob('*.java'))+sorted(generated.rglob('*.java'))
    argfile = BUILD / 'javac-sources.txt'
    argfile.write_text('\n'.join('"' + win_short(p).replace('\\', '/') + '"' for p in sources) + '\n', encoding='utf-8')
    classpath = os.pathsep.join(win_short(p) for p in [ANDROID,*dependencies])
    run(exe(JDK/'bin','javac'),'-encoding','UTF-8','-source','8','-target','8','-Xlint:-options','-classpath',classpath,'-d',BUILD/'classes','@'+str(argfile))
    with zipfile.ZipFile(BUILD/'classes.jar','w',zipfile.ZIP_DEFLATED) as z:
        for p in (BUILD/'classes').rglob('*.class'): z.write(p,p.relative_to(BUILD/'classes').as_posix())
    run(exe(JDK/'bin','java'),'-cp',SDK/'lib/d8.jar','com.android.tools.r8.D8','--release','--min-api','23','--lib',ANDROID,'--output',BUILD/'dex',BUILD/'classes.jar',*dependencies)
    with zipfile.ZipFile(BUILD/'resources.apk') as source, zipfile.ZipFile(BUILD/'unsigned.apk','w',zipfile.ZIP_DEFLATED,compresslevel=9) as dest:
        for entry in source.infolist():dest.writestr(entry,source.read(entry.filename))
        for dex in (BUILD/'dex').glob('*.dex'):dest.write(dex,dex.name)
        for name,data in native_files.items():dest.writestr(name,data)
    run(exe(SDK,'zipalign'),'-f','4',BUILD/'unsigned.apk',BUILD/'aligned.apk')
    release_mode = os.environ.get('MARCOMOVIE_RELEASE', '') == '1' or 'MARCOMOVIE_SIGNING_KEY' in os.environ
    key=Path(os.environ.get('MARCOMOVIE_SIGNING_KEY',str(ROOT/'android/private/development.p12')));key.parent.mkdir(parents=True,exist_ok=True)
    if not key.exists():
        if release_mode:
            raise RuntimeError(f'Release/explicit signing key missing; refusing to auto-generate: {key}')
        run(exe(JDK/'bin','keytool'),'-genkeypair','-keystore',key,'-storetype','PKCS12','-alias','marcomovie','-storepass:env','MARCOMOVIE_KEY_PASSWORD','-keypass:env','MARCOMOVIE_KEY_PASSWORD','-keyalg','RSA','-keysize','2048','-validity','10000','-dname','CN=Pilipala, OU=Marco Movie Preview')
    manifest_root=ET.parse(SRC/'AndroidManifest.xml').getroot()
    version=manifest_root.get('{http://schemas.android.com/apk/res/android}versionName')
    version_code=int(manifest_root.get('{http://schemas.android.com/apk/res/android}versionCode','0'))
    edition_versions_file = ROOT / 'android/edition-versions.json'
    edition_versions = json.loads(edition_versions_file.read_text(encoding='utf-8')) if edition_versions_file.exists() else {}
    tv_meta = edition_versions.get('android-tv', {})
    mobile_meta = edition_versions.get('android-mobile', {})
    tv_version = tv_meta.get('versionName', version)
    tv_version_code = int(tv_meta.get('versionCode', version_code))
    mobile_version = mobile_meta.get('versionName', version)
    mobile_version_code = int(mobile_meta.get('versionCode', version_code))
    if tv_version != version or tv_version_code != version_code:
        tv_manifest = BUILD / 'AndroidManifest.tv.xml'
        tv_xml = (SRC / 'AndroidManifest.xml').read_text(encoding='utf-8')
        tv_xml = re.sub(r'android:versionCode="[^"]+"', f'android:versionCode="{tv_version_code}"', tv_xml)
        tv_xml = re.sub(r'android:versionName="[^"]+"', f'android:versionName="{tv_version}"', tv_xml)
        tv_manifest.write_text(tv_xml, encoding='utf-8')
        run(exe(SDK,'aapt2'),'link','-o',BUILD/'resources.apk','--manifest',tv_manifest,'-I',ANDROID,'-A',SRC/'assets','-A',catpaw_tv_assets,'-A',python_tv_assets,*ui_spec_asset_args,'--auto-add-overlay',*extra,*overlays,'-R',BUILD/'resources.zip')
        with zipfile.ZipFile(BUILD/'resources.apk') as source, zipfile.ZipFile(BUILD/'unsigned.apk','w',zipfile.ZIP_DEFLATED,compresslevel=9) as dest:
            for entry in source.infolist():dest.writestr(entry,source.read(entry.filename))
            for dex in (BUILD/'dex').glob('*.dex'):dest.write(dex,dex.name)
            for name,data in native_files.items():dest.writestr(name,data)
        run(exe(SDK,'zipalign'),'-f','4',BUILD/'unsigned.apk',BUILD/'aligned.apk')
    version = tv_version
    version_code = tv_version_code
    apk=DIST/package_name(version, 'tv')
    run(exe(JDK/'bin','java'),'-jar',SDK/'lib/apksigner.jar','sign','--ks',key,'--ks-key-alias','marcomovie','--ks-pass','env:MARCOMOVIE_KEY_PASSWORD','--out',apk,BUILD/'aligned.apk')
    signature=run(exe(JDK/'bin','java'),'-jar',SDK/'lib/apksigner.jar','verify','--verbose','--print-certs',apk,capture=True)
    cert_match=re.search(r'certificate SHA-256 digest:\s*([0-9a-fA-F]{64})',signature)
    signer_sha256=cert_match.group(1).lower() if cert_match else ''
    expected_signer=os.environ.get('MARCOMOVIE_EXPECTED_SIGNER_SHA256','2549f01e89c41201ea171847048228c6df79a7c57fff2ec9a439195c757a80de' if os.environ.get('MARCOMOVIE_RELEASE','')=='1' else '').strip().lower()
    if expected_signer and signer_sha256!=expected_signer:
        raise RuntimeError(f'APK signer certificate mismatch: got {signer_sha256}, expected {expected_signer}')
    alignment=run(exe(SDK,'zipalign'),'-c','4',apk,capture=True)
    badging=run(exe(SDK,'aapt'),'dump','badging',apk,capture=True)
    digest=hashlib.sha256(apk.read_bytes()).hexdigest()
    git_commit='';git_dirty=False
    if (ROOT/'.git').exists():
        try:
            git_commit=subprocess.run(['git','rev-parse','HEAD'],cwd=ROOT,capture_output=True,text=True,check=True).stdout.strip()
            git_dirty=bool(subprocess.run(['git','status','--porcelain'],cwd=ROOT,capture_output=True,text=True,check=True).stdout.strip())
        except Exception:
            pass
    (DIST/(apk.name+'.sha256')).write_text(digest+'  '+apk.name+'\n',encoding='ascii')
    compatibility_alias(apk, version, 'tv')
    mobile_manifest=BUILD/'AndroidManifest.mobile.xml'
    mobile_pkg='com.lemon.yingshi.mobile'
    mobile_xml=(SRC/'AndroidManifest.xml').read_text(encoding='utf-8')
    # Separate applicationId from TV; Java classes stay under com.lemon.yingshi.tv.*
    mobile_xml=mobile_xml.replace('package="com.lemon.yingshi.tv"','package="'+mobile_pkg+'"')
    mobile_xml=mobile_xml.replace('android:label="柠檬影视TV"','android:label="柠檬影视"')
    mobile_xml=mobile_xml.replace('android:authorities="com.lemon.yingshi.tv.updates"','android:authorities="'+mobile_pkg+'.updates"')
    mobile_xml=mobile_xml.replace('android:name=".UpdateApkProvider"','android:name="com.lemon.yingshi.tv.UpdateApkProvider"')
    mobile_xml=mobile_xml.replace('android:name=".MainActivity"','android:name="com.lemon.yingshi.tv.MainActivity"')
    mobile_xml=mobile_xml.replace('android:value="tv"','android:value="mobile"').replace('android:icon="@mipmap/mm_tv_launcher"','android:icon="@mipmap/mm_launcher"').replace(' android:banner="@mipmap/mm_tv_banner"','').replace('<category android:name="android.intent.category.LEANBACK_LAUNCHER" />','')
    mobile_xml=re.sub(r'android:versionCode="[^"]+"', f'android:versionCode="{mobile_version_code}"', mobile_xml)
    mobile_xml=re.sub(r'android:versionName="[^"]+"', f'android:versionName="{mobile_version}"', mobile_xml)
    mobile_manifest.write_text(mobile_xml,encoding='utf-8')
    run(exe(SDK,'aapt2'),'link','-o',BUILD/'resources-mobile.apk','--manifest',mobile_manifest,'-I',ANDROID,'-A',SRC/'assets','-A',catpaw_mobile_assets,'-A',python_mobile_assets,*ui_spec_asset_args,'--auto-add-overlay',*extra,*overlays,'-R',BUILD/'resources.zip')
    with zipfile.ZipFile(BUILD/'resources-mobile.apk') as source, zipfile.ZipFile(BUILD/'unsigned-mobile.apk','w',zipfile.ZIP_DEFLATED,compresslevel=9) as dest:
        for entry in source.infolist():dest.writestr(entry,source.read(entry.filename))
        for dex in (BUILD/'dex').glob('*.dex'):dest.write(dex,dex.name)
        for name,data in native_files_mobile.items():dest.writestr(name,data)
    run(exe(SDK,'zipalign'),'-f','4',BUILD/'unsigned-mobile.apk',BUILD/'aligned-mobile.apk')
    mobile_apk=DIST/package_name(mobile_version, 'mobile')
    run(exe(JDK/'bin','java'),'-jar',SDK/'lib/apksigner.jar','sign','--ks',key,'--ks-key-alias','marcomovie','--ks-pass','env:MARCOMOVIE_KEY_PASSWORD','--out',mobile_apk,BUILD/'aligned-mobile.apk')
    run(exe(JDK/'bin','java'),'-jar',SDK/'lib/apksigner.jar','verify','--verbose','--print-certs',mobile_apk,capture=True)
    run(exe(SDK,'zipalign'),'-c','4',mobile_apk,capture=True)
    mobile_digest=hashlib.sha256(mobile_apk.read_bytes()).hexdigest()
    (DIST/(mobile_apk.name+'.sha256')).write_text(mobile_digest+'  '+mobile_apk.name+'\n',encoding='ascii')
    compatibility_alias(mobile_apk, mobile_version, 'mobile')
    (BUILD/'apk-signature.txt').write_text(signature,encoding='utf-8')
    (BUILD/'apk-badging.txt').write_text(badging,encoding='utf-8')
    result={'apk':apk.name,'sha256':digest,'bytes':apk.stat().st_size,'mobile_apk':mobile_apk.name,'mobile_sha256':mobile_digest,'mobile_bytes':mobile_apk.stat().st_size,'signature_verified':True,'signer_sha256':signer_sha256,'zipalign_verified':True,'package':'com.lemon.yingshi.tv','mobile_package':mobile_pkg,'version':version,'version_code':version_code,'mobile_version':mobile_version,'mobile_version_code':mobile_version_code,'git_commit':git_commit,'git_dirty':git_dirty,'min_sdk':23,'target_sdk':28,'device_install_tested':False,'device_playback_tested':False,'signing':'release-verified signing key' if expected_signer else 'independent local development key; not a store release'}
    (BUILD/'build-validation.json').write_text(json.dumps(result,indent=2),encoding='utf-8')
    print(json.dumps(result,indent=2))

if __name__=='__main__':main()
