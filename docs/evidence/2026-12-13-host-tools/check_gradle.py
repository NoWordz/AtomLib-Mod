from pathlib import Path
import os,subprocess
base=Path("build/host-tools").resolve()
root=base/"fixture2"
root.mkdir(exist_ok=True)
(root/"settings.gradle").write_text("rootProject.name='checkProbe'")
(root/"build.gradle").write_text("""buildscript {
 repositories { maven { url=uri('../maven') }; mavenCentral() }
 dependencies {
  classpath 'com.atom.lib:atomlib-frontend-checker:0.11.0'
  classpath 'org.ow2.asm:asm:9.9'
 }
}
apply plugin: 'java'
apply plugin: com.atom.lib.frontend.checker.RenderCheckPlugin
sourceSets { client { compileClasspath += main.output } }
tasks.register('runClient') { doLast { println "STARTED" } }
atomlibRenderCheck {
 strict.set(project.hasProperty('strict'))
 if (project.hasProperty('missing')) hostClasses.from(files('missing-host.jar'))
}
""")
def java(src,text):
 p=root/"src"/src/"java/Probe.java"
 p.parent.mkdir(parents=True,exist_ok=True)
 p.write_text(text)
java("main","package com.atom.lib.client.render; public class Probe {}")
java("test","class BadTest {}")
for n,strict,bad in [('bad',True,True),('warn',False,True),('good',True,False)]:
 java("client", """package com.atom.lib.client.render;
 class SkijaRenderBridge {}
 class MinecraftRenderBridge { static MinecraftRenderBridge get(){ return null; } }
 class Screen { Object draw() {return """+("new SkijaRenderBridge()" if bad else "MinecraftRenderBridge.get()")+";} }")
 args=[str(Path.cwd()/'gradlew.bat'),'--offline','--console=plain','runClient']+(['-Pstrict'] if strict else [])
 p=subprocess.run(args,cwd=root,capture_output=True)
 data=p.stdout+p.stderr
 (base/f'{n}.log').write_bytes(data)
 assert (p.returncode!=0)==(bad and strict) and (b'STARTED' in data)==(not (bad and strict)) and (b'AL001' in data)==bad and b'classes=4 ' in data,data[-1200:]
 print('PASS',n,flush=True)
for strict in (True,False):
 args=[str(Path.cwd()/'gradlew.bat'),'--offline','--console=plain','runClient','-Pmissing']+(['-Pstrict'] if strict else [])
 p=subprocess.run(args,cwd=root,capture_output=True)
 data=p.stdout+p.stderr
 (base/f'missing-{strict}.log').write_bytes(data)
 assert (p.returncode!=0)==strict and (b'STARTED' in data)!=strict and b'missing render check input' in data,data[-1200:]
 print('PASS missing',strict,flush=True)
