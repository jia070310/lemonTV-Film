from pathlib import Path
import os, subprocess, sys
root=Path(__file__).resolve().parents[2]
sys.path.insert(0, str(root/'android/tests'))
from java_dependencies import ensure_json_jar
jdk=Path(os.environ.get('MARCOMOVIE_JDK',os.environ.get('JAVA_HOME','missing-jdk')))
suffix='.exe' if os.name=='nt' else ''
out=root/'android/build/update-checks';out.mkdir(parents=True,exist_ok=True)
java_root=root/'android/src/main/java/com/lemon/yingshi/tv'
jar=ensure_json_jar()
cp=str(jar)
sources=[java_root/name for name in ['UpdatePolicy.java','TvLayoutPolicy.java']]
subprocess.run([str(jdk/('bin/javac'+suffix)),'-encoding','UTF-8','-cp',cp,'-d',str(out),*map(str,sources),str(root/'android/tests/UpdateLayoutChecks.java')],check=True)
subprocess.run([str(jdk/('bin/java'+suffix)),'-cp',str(out)+os.pathsep+cp,'com.lemon.yingshi.tv.UpdateLayoutChecks'],check=True)
subprocess.run([str(jdk/('bin/javac'+suffix)),'-encoding','UTF-8','-source','8','-target','8','-Xlint:-options','-cp',str(out)+os.pathsep+cp,'-d',str(out),str(java_root/'UpdateRelease.java'),str(java_root/'ReleaseNotesFormatter.java'),str(root/'android/tests/UpdateEditionChecks.java')],check=True)
subprocess.run([str(jdk/('bin/java'+suffix)),'-cp',str(out)+os.pathsep+cp,'com.lemon.yingshi.tv.UpdateEditionChecks'],check=True)
