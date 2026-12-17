"""Build standalone AtomLib starter archives from the existing Fabric example and the platform matrix."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tomllib
import zipfile

ROOT = Path(__file__).resolve().parent
BASE = ROOT / "fabric-1.21.1"
PORTS = ROOT / "ports"
TARGETS = json.loads((ROOT.parent / "versions/targets.json").read_text(encoding="utf8"))["targets"]
JAVA = "src/main/java/com/niuqu/atomlibstarter/"
RES = "src/main/resources/"
LANG = "assets/atomlibstarter/lang/"
ORIGINAL = "1.21.1-fabric"
GUI = {"1.21.11-fabric", "26.1.2-fabric", "26.2-fabric", "26.3-fabric"}
NEW_GUI = {"26.2-fabric", "26.3-fabric"}


def read(path):
    return path.read_text(encoding="utf-8-sig")


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def replace(text, old, new):
    require(text.count(old) == 1, f"Shared template changed near {old!r}")
    return text.replace(old, new)


def fill(name, **values):
    text = read(PORTS / name)
    for key, value in values.items():
        token = "@" + key + "@"
        require(token in text, f"Missing {token} in {name}")
        text = text.replace(token, str(value))
    require(not re.search(r"@[A-Z_]+@", text), f"Unexpanded token in {name}")
    return text


def client(key, target):
    loader = target["loader"]
    category = '"key.categories.atomlibstarter"'
    if key in GUI:
        category = 'KeyMapping.Category.register(net.minecraft.resources.Identifier.fromNamespaceAndPath(ID, "orbit"))'
    files = {}
    interface = ""
    if loader == "fabric":
        modern = target.get("remap") is False
        helper = "KeyMappingHelper" if modern else "KeyBindingHelper"
        package = "keymapping" if modern else "keybinding"
        method = "registerKeyMapping" if modern else "registerKeyBinding"
        imports = f"""import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.{package}.v1.{helper};"""
        interface = "implements ClientModInitializer "
        registration = f"""    @Override public void onInitializeClient() {{
        {helper}.{method}(OPEN);
        ClientTickEvents.END_CLIENT_TICK.register(StarterClient::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(StarterClient::stop);
    }}"""
    else:
        neo = loader == "neoforge"
        fml = "net.neoforged.fml" if neo else "net.minecraftforge.fml"
        bus = ("net.neoforged.bus" if neo else "net.minecraftforge.eventbus") + ".api.IEventBus"
        files[JAVA + "StarterMod.java"] = fill("StarterMod.java.in", FML=fml, BUS=bus,
            ARGS="IEventBus bus" if neo else "",
            MOD_BUS="bus" if neo else "net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext.get().getModEventBus()")
        namespace = "net.neoforged.neoforge" if neo else "net.minecraftforge"
        game = "NeoForge" if neo else "MinecraftForge"
        event = "client.event.ClientTickEvent" if neo else "event.TickEvent"
        tick = "ClientTickEvent.Post" if neo else "TickEvent.ClientTickEvent"
        check = "" if neo else "if (event.phase == TickEvent.Phase.END) "
        imports = f"""import {bus};
import {namespace}.client.event.RegisterKeyMappingsEvent;
import {namespace}.common.{game};
import {namespace}.event.GameShuttingDownEvent;
import {namespace}.{event};"""
        registration = f"""    static void init(IEventBus modBus) {{
        modBus.addListener((RegisterKeyMappingsEvent event) -> event.register(OPEN));
        {game}.EVENT_BUS.addListener(({tick} event) -> {{
            {check}tick(Minecraft.getInstance());
        }});
        {game}.EVENT_BUS.addListener((GameShuttingDownEvent event) -> stop(Minecraft.getInstance()));
    }}"""
    files[JAVA + "StarterClient.java"] = fill("StarterClient.java.in", IMPORTS=imports,
        INTERFACE=interface, CATEGORY=category, REGISTRATION=registration,
        CURRENT="client.gui.screen()" if key in NEW_GUI else "client.screen",
        SET_SCREEN="client.gui.setScreen" if key in NEW_GUI else "client.setScreen")
    main = JAVA + "StarterClient.java"
    files[main] = files[main].replace("import org.lwjgl.glfw.GLFW;\n","").replace(
        "InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O", "InputConstants.KEY_O")
    if key=="1.21.11-fabric":
        files[main] = files[main].replace("client.player.sendSystemMessage(", "client.player.displayClientMessage(").replace(
            'status.detail()));', 'status.detail()), false);').replace(
            'Component.translatable("atomlibstarter.preparing"));','Component.translatable("atomlibstarter.preparing"), true);')
    return files


def screen(key):
    text = read(BASE / JAVA / "OrbitScreen.java")
    graphics = "GuiGraphicsExtractor" if key.startswith("26.") else "GuiGraphics"
    text = replace(text, "net.minecraft.client.gui.DrawContext", "net.minecraft.client.gui." + graphics)
    text = replace(text, "net.minecraft.client.gui.screen.Screen", "net.minecraft.client.gui.screens.Screen")
    text = replace(text, "net.minecraft.text.Text", "net.minecraft.network.chat.Component")
    text = text.replace("Text.translatable", "Component.translatable")
    text = replace(text, "DrawContext graphics", graphics + " graphics")
    text = replace(text, "client.getWindow()", "minecraft.getWindow()")
    text = text.replace("getFramebufferWidth()", "getWidth()").replace("getFramebufferHeight()", "getHeight()")
    text = replace(text, "window.getScaleFactor()", "window.getGuiScale()")
    if key not in GUI:
        return replace(text, "graphics.draw();", "graphics.flush();")
    text = replace(text, "import com.atom.lib.client.render.PageRenderer;", """import com.atom.lib.client.render.PageRenderer;
import com.atom.lib.client.render.GuiTextureLayer;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;""")
    text = replace(text, "    private final PageRenderer page;", """    private final PageRenderer page;
    private final GuiTextureLayer gui;""")
    text = replace(text, "            resources.own(page);", """            resources.own(page);
            gui = new GuiTextureLayer("atomlibstarter orbit");
            resources.own(gui);""")
    if key.startswith("26."):
        text = replace(text, "void render(", "void extractRenderState(")
    if key in NEW_GUI:
        state = "minecraft.gameRenderer.gameRenderState().guiRenderState"
    elif key == "26.1.2-fabric":
        state = "minecraft.gameRenderer.getGameRenderState().guiRenderState"
    else:
        state = "((com.niuqu.atomlibstarter.mixin.GuiStateAccess) graphics).atomlibstarter$state()"
    text = replace(text, "        graphics.draw(); // Complete Minecraft batches before borrowing the shared bridge.",
        """        // Reserve the current GUI stratum before painting. Vanilla owns final submission.
        if (gui.reserve(""" + state + """) == null) {
            displayed = null;
            return;
        }""")
    text = replace(text, "        page.drawMain();", """        gui.draw((canvas, frame) -> {
            canvas.clear(0);
            page.drawInto(frame);
        });""")
    text = replace(text, "import org.lwjgl.glfw.GLFW;", "import com.mojang.blaze3d.platform.InputConstants;")
    return (text[:text.index("    @Override public boolean keyPressed")] +
            read(PORTS / "modern-input.java.in").replace("GLFW.GLFW_KEY_SPACE", "InputConstants.KEY_SPACE") + "\n" + text[text.index("    void release()"):])

def gradle(key, target):
    mc, loader = target["minecraft"], target["loader"]
    platform = ROOT.parent / "platforms" / key
    build = read(BASE / "build.gradle")
    build = build.replace("of(21)", f"of({target['java']})").replace("release = 21", f"release = {target['java']}")
    settings = read(platform / "settings.gradle").split("rootProject.name")[0] + "rootProject.name = 'atomlibstarter'\n"
    props = read(BASE / "gradle.properties").split("minecraft_version=")[0]
    old = dict(row.split("=",1) for row in read(BASE / "gradle.properties").splitlines() if "=" in row)
    props += f"minecraft_version={mc}\natomlib_version={old['atomlib_version']}\nmod_version={old['mod_version']}\n"
    if loader == "fabric":
        plugin = re.search(r"id '([^']*loom[^']*)' version '([^']+)'", read(platform / "build.gradle"))
        require(plugin and plugin[2] == target["loom"], f"Loom drift on {key}")
        build = replace(build, "id 'fabric-loom' version '1.7.4'", plugin[0])
        props += f"loader_version={target['fabricLoader']}\nfabric_api_version={target['fabricApi']}\n"
        if target.get("remap") is False:
            build = replace(build, "includeGroup 'org.lwjgl'",
                    "includeVersionByRegex('org[.]lwjgl', '.*', '[0-9]+[.][0-9]+[.][0-9]+')")
            if key in NEW_GUI:
                props += "fabric.loom.disableObfuscation=true\n"
            build = build.replace("modImplementation ", "implementation ")
            build = replace(build, '    mappings "net.fabricmc:yarn:${project.yarn_mappings}:v2"\n', "")
        else:
            build = replace(build, 'mappings "net.fabricmc:yarn:${project.yarn_mappings}:v2"', 'mappings loom.officialMojangMappings()')
        build = build.replace("atomlib-1.21.1-fabric:", f"atomlib-{key}:")
    else:
        neo = loader == "neoforge"
        props += "loader_version=" + target["neoForge" if neo else "forge"] + "\n"
        plugin = (f"id 'net.neoforged.moddev' version '{target['modDevGradle']}'" if neo else
                  f"id 'net.minecraftforge.gradle' version '{target['forgeGradle']}'")
        build = replace(build, "id 'fabric-loom' version '1.7.4'", plugin)
        conf = """neoForge {
    version = project.loader_version
    mods { atomlibstarter { sourceSet sourceSets.main } }
    runs { client { client() } }
}
""" if neo else """minecraft {
    mappings channel: 'official', version: project.minecraft_version
    runs {
        client {
            workingDirectory project.file('run')
            mods { atomlibstarter { source sourceSets.main } }
        }
    }
}

tasks.named('jar') { finalizedBy 'reobfJar' }
"""
        deps = "" if neo else '    minecraft "net.minecraftforge:forge:${project.minecraft_version}-${project.loader_version}"\n'
        build = build[:build.index("dependencies {\n    minecraft")] + conf + "\ndependencies {\n" + deps + \
                '    implementation "com.atom.lib:atomlib-' + key + ':${project.atomlib_version}"\n}\n\n' + build[build.index("tasks.withType"):]
        if not neo:
            # Forge publishes SRG names. Route mapped virtual versions to ForgeGradle's own repository.
            coordinate = '"com.atom.lib:atomlib-' + key + ':${project.atomlib_version}"'
            locked = dict(line.split("=",1) for line in read(ROOT.parent / "versions/dependencies.properties").splitlines() if "=" in line)
            # fg.deobf drops the original POM. The development compiler needs just the two APIs.
            api = "".join(f'    compileOnly("io.github.humbleui:{artifact}:{locked[name]}") {{ transitive = false }}\n'
                          for artifact, name in (("skija-shared","skija"),("types","types")))
            build = replace(build, "    implementation " + coordinate, api+"    implementation fg.deobf(" + coordinate + ")")
            build = replace(build, "url = file(project.atomlibRepo).toURI() } }\n        filter { includeGroup 'com.atom.lib' }",
                    "url = file(project.atomlibRepo).toURI() } }\n        filter { includeVersion 'com.atom.lib', 'atomlib-" + key + "', project.atomlib_version }")
        build = build.replace("fabric.mod.json","META-INF/" + ("neoforge." if neo else "") + "mods.toml")
    return {"build.gradle":build, "settings.gradle":settings, "gradle.properties":props}


def metadata(key, target):
    loader = target["loader"]
    if loader == "fabric":
        mod = json.loads(read(BASE / RES / "fabric.mod.json"))
        mod["depends"]["minecraft"] = target["minecraft"]
        mod["depends"]["java"] = f">={target['java']}"
        files = {}
        if key == "1.21.11-fabric":
            mod["mixins"] = ["atomlibstarter.mixins.json"]
            files[RES+"atomlibstarter.mixins.json"] = json.dumps(dict(required=True,
                package="com.niuqu.atomlibstarter.mixin", compatibilityLevel="JAVA_21", client=["GuiStateAccess"]),indent=2)+"\n"
            files[JAVA+"mixin/GuiStateAccess.java"] = read(PORTS / "GuiStateAccess.java.in")
        files[RES+"fabric.mod.json"] = json.dumps(mod,indent=2,ensure_ascii=False)+"\n"
        return files
    neo = loader == "neoforge"
    path = RES+"META-INF/"+("neoforge." if neo else "")+"mods.toml"
    return {path:fill("mods.toml.in", FML_VERSION=4 if neo else 47, LOADER=loader,
                REQUIRED='type="required"' if neo else "mandatory=true",
                VERSION=target["neoForge" if neo else "forge"], MINECRAFT=target["minecraft"],
                DISPLAY_TEST="" if neo else 'displayTest="IGNORE_ALL_VERSION"\n')}


def readmes(key, target, properties):
    props = dict(row.split("=",1) for row in properties.splitlines() if "=" in row)
    loader = target["loader"]
    fabric, neo = loader=="fabric", loader=="neoforge"
    name = {"fabric":"Fabric","forge":"Forge","neoforge":"NeoForge"}[loader]
    meta = "fabric.mod.json" if fabric else ("META-INF/neoforge.mods.toml" if neo else "META-INF/mods.toml")
    if fabric:
        tools = f"Loom {target['loom']}, Fabric Loader {target['fabricLoader']}, Fabric API {target['fabricApi']}"
    else:
        tools = f"ModDevGradle {target['modDevGradle']}, NeoForge {target['neoForge']}" if neo else f"ForgeGradle {target['forgeGradle']}, Forge {target['forge']}"
    result = {}
    for en, file in [(False,"README.md"),(True,"README_EN.md")]:
        mapping = ("Minecraft runs with official names." if en else "Minecraft 使用官方命名。")
        if loader=="forge":
            mapping = ("ForgeGradle maps the AtomLib dependency with `fg.deobf` for development and runs `reobfJar` on the host artifact." if en
                       else "ForgeGradle 通过 `fg.deobf` 把 AtomLib 依赖转为开发命名，通过 `reobfJar` 生成安装包。")
        draw = ("It flushes lower Minecraft batches before drawing to the main target." if en
                else "先提交下层原版批次，再画主目标。")
        if key in GUI:
            draw = ("It reserves a GUI texture, calls `page.drawInto(frame)` and keeps the texture alive for vanilla submission." if en
                    else "先预约 GUI 纹理，用 `page.drawInto(frame)` 绘制，让原版消费纹理后再释放。")
        entry = "" if fabric else ("The client-side gate lives in `StarterMod`." if en else "通用入口 `StarterMod` 只在客户端注册事件。")
        rename = ""
        if key=="1.21.11-fabric":
            rename = ("Update `atomlibstarter.mixins.json` and its accessor package together." if en
                      else "同步调整 `atomlibstarter.mixins.json` 和访问器包名。")
        if not fabric:
            rename = ("Also rename the mod source set in `build.gradle`." if en else "同时修改 `build.gradle` 的模组源集名。")
        result[file] = fill(file+".in",PLATFORM=name+" "+target["minecraft"], KEY=key,
            JDK=target["java"], GRADLE=target["gradle"], TOOLS=tools, ATOM=props["atomlib_version"],
            VERSION=props["mod_version"], API=((" and **Fabric API**" if en else " 与 **Fabric API**") if fabric else ""),
            MAPPING=mapping, ENTRY=entry, DRAW=draw, RENAME=rename, META=meta)
    return result


def files_for(key, target):
    platform = ROOT.parent / "platforms" / key
    names = [".gitignore","gradlew","gradlew.bat","gradle/WRAPPER-NOTICE.txt",
             "gradle/wrapper/gradle-wrapper.jar","gradle/wrapper/gradle-wrapper.properties",
             "README.md","README_EN.md","settings.gradle","gradle.properties","build.gradle",
             RES+"fabric.mod.json",RES+LANG+"en_us.json",RES+LANG+"zh_cn.json"]
    names += [JAVA+n+".java" for n in ("StarterClient","OrbitScreen","OrbitClock","OrbitArt")]
    files = {name:(BASE/name).read_bytes() for name in names}
    if key == ORIGINAL:
        return files
    for name in names:
        if name.startswith("gradle/") or name in ("gradlew","gradlew.bat"):
            files[name] = (platform/name).read_bytes()
    require(f"gradle-{target['gradle']}-bin.zip" in files["gradle/wrapper/gradle-wrapper.properties"].decode(), key)
    del files[RES+"fabric.mod.json"]
    sources = gradle(key,target) | client(key,target) | metadata(key,target)
    sources[JAVA+"OrbitScreen.java"] = screen(key)
    sources.update(readmes(key, target, sources["gradle.properties"]))
    if key in GUI:
        for locale in ("en_us","zh_cn"):
            name = RES+LANG+locale+".json"
            sources[name] = read(BASE/name).replace("key.categories.atomlibstarter","key.category.atomlibstarter.orbit")
    for name, value in sources.items():
        files[name] = value.encode("utf8")
    return files


def matrix():
    targets = json.loads(json.dumps(TARGETS))
    # The optional Fabric API key binding module raises the example's minimum above the library loader.
    targets["1.20.1-fabric"]["fabricLoader"] = "0.16.10"
    return targets


def package(key, target, out):
    files = files_for(key,target)
    archive = out / "zips" / f"atomlibstarter-{key}.zip"
    archive.parent.mkdir(parents=True,exist_ok=True)
    with zipfile.ZipFile(archive,"x",compression=zipfile.ZIP_DEFLATED) as z:
        for name,data in sorted(files.items()):
            entry = zipfile.ZipInfo(name)
            entry.create_system = 3
            entry.external_attr = (0o100755 if name=="gradlew" else 0o100644)<<16
            z.writestr(entry,data,compress_type=zipfile.ZIP_DEFLATED)
    with zipfile.ZipFile(archive) as z:
        require(z.testzip() is None and set(z.namelist())==set(files), f"Invalid archive {archive}")
        project=out/"projects"/key
        z.extractall(project)
        (project/"gradlew").chmod(0o755)
    return archive,project

def digest(file):
    return sha256(file.read_bytes()).hexdigest()


def check_jar(jar, key, target):
    with zipfile.ZipFile(jar) as z:
        names = z.namelist()
        require(z.testzip() is None and len(set(names)) == len(names), "Corrupt or duplicate entries")
        require(not any(n.endswith((".dll",".so",".dylib",".jar",".jfc")) or
                        n.endswith(".class") and not n.startswith("com/niuqu/atomlibstarter/") for n in names),
                "Unexpected bundled classes, natives or libraries")
        for name in ("OrbitArt","OrbitClock","StarterClient","OrbitScreen"):
            require("com/niuqu/atomlibstarter/"+name+".class" in names, "Missing "+name)
        locales = [json.loads(z.read(LANG+lang+".json")) for lang in ("zh_cn","en_us")]
        require(len(locales[0]) == 10 and locales[0].keys() == locales[1].keys(), "Locale mismatch")
        for k,v in locales[0].items():
            require(v and locales[1][k] and v.count("%s")==locales[1][k].count("%s"),k)
        if target["loader"] == "fabric":
            mod=json.loads(z.read("fabric.mod.json"))
            require(mod["id"]=="atomlibstarter" and mod["environment"]=="client" and
                    mod["entrypoints"]["client"]==["com.niuqu.atomlibstarter.StarterClient"] and
                    mod["depends"]["minecraft"]==target["minecraft"] and "atomlib" in mod["depends"]
                    and "fabric-api" in mod["depends"] and not mod.get("jars"),"Fabric metadata mismatch")
            if key=="1.21.11-fabric":
                require("atomlibstarter.mixins.json" in mod["mixins"] and
                        "com/niuqu/atomlibstarter/mixin/GuiStateAccess.class" in names,"Missing GUI accessor")
        else:
            prefix="neoforge." if target["loader"]=="neoforge" else ""
            doc=tomllib.loads(z.read("META-INF/"+prefix+"mods.toml").decode())
            require(doc["mods"][0]["modId"]=="atomlibstarter" and
                    "com/niuqu/atomlibstarter/StarterMod.class" in names,"Missing mod")
            deps={d["modId"]:d for d in doc["dependencies"]["atomlibstarter"]}
            require(deps["atomlib"]["side"]=="CLIENT" and deps["minecraft"]["versionRange"]==
                    f"[{target['minecraft']}]","Loader metadata mismatch")


def build(key, target, project, repo, log):
    version = target["java"]
    home = os.environ.get(f"JAVA{version}_HOME") or os.environ.get("JAVA_HOME")
    require(home, f"Set JAVA{version}_HOME to JDK {version}")
    java = Path(home)/"bin"/("java.exe" if os.name=="nt" else "java")
    require(java.is_file(), f"Missing {java}")
    env=dict(os.environ, JAVA_HOME=home, PATH=str(java.parent)+os.pathsep+os.environ["PATH"])
    cmd = [str(java), "-Dfile.encoding=UTF-8", "-classpath", "gradle/wrapper/gradle-wrapper.jar",
           "org.gradle.wrapper.GradleWrapperMain", "--offline", "--console=plain", "--no-daemon", "--max-workers=2",
           "-PatomlibRepo="+str(repo), "-PatomlibGuideLanguage=en", "atomlibRenderGuide", "build", "tasks", "--all"]
    with log.open("w",encoding="utf8") as out:
        print(json.dumps(cmd),file=out,flush=True)
        proc=subprocess.run(cmd, cwd=project,env=env,stdout=out,stderr=subprocess.STDOUT)
    require(proc.returncode==0,f"Gradle exit {proc.returncode}, see {log}")
    text=read(log)
    require("BUILD SUCCESSFUL" in text and re.search(r"(?m)^runClient(?: |$)",text),"No successful build or runClient")
    line=next((l for l in text.splitlines() if "AtomLib render check: classes=" in l),"")
    require("risks=0" in line and "PageRenderer.prepare" in line and
            ("PageRenderer.drawInto" if key in GUI else "PageRenderer.drawMain") in line,"Missing page verification: "+line)
    jars = [f for f in (project/"build/libs").glob("*.jar") if not f.name.endswith(("-sources.jar","-dev.jar"))]
    require(len(jars)==1,f"Expected one host JAR {jars}")
    check_jar(jars[0],key,target)
    return dict(jar=str(jars[0].relative_to(project)),sha256=digest(jars[0]),check=line)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--target",action="append",choices=TARGETS)
    parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--repo",type=Path,help="Also build offline using the unpacked AtomLib Maven input")
    parser.add_argument("--jobs",type=int,default=1)
    args=parser.parse_args()
    items=matrix()
    keys=args.target or list(items)
    require(len(keys)==len(set(keys)) and args.jobs>0,"Duplicate target or invalid job count")
    out=args.out.resolve()
    repo=args.repo.resolve() if args.repo else None
    if repo: require((repo/"com/atom/lib/atomlib-frontend-checker").is_dir(),"Invalid Maven input")
    out.mkdir(parents=True,exist_ok=False)
    (out/"logs").mkdir()
    def run(key):
        result={"target":key}
        try:
            archive,project=package(key,items[key],out)
            result.update(zip=archive.name,zipSha256=digest(archive))
            if repo:
                print("BUILD",key,flush=True)
                result.update(build(key,items[key],project,repo,out/"logs"/(key+".log")))
        except Exception as error:
            result["error"]=repr(error)
        print("FAIL" if "error" in result else "PASS",key,result.get("error",""),flush=True)
        return result
    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        results=list(pool.map(run,keys))
    (out/"results.json").write_text(json.dumps(results,indent=2,ensure_ascii=False)+"\n",encoding="utf8")
    return int(any("error" in row for row in results))


if __name__=="__main__":
    sys.exit(main())
