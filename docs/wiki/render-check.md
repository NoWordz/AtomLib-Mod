# 宿主接入检查与性能定位

适用于 0.11.0 本地候选。新模组从第一屏开始就用共享桥。宿主可以自己创建离屏目标、写 GLSL、接管输入和动画。一个 Minecraft 原生 GL 上下文只交给一座 AtomLib 桥。不同 FBO 并不能隔离两座桥。

先看[绘制方式与优化范围](choosing-atomlib.md)。配置下方插件后，即使还没有 Java 源文件，也可运行 `./gradlew atomlibRenderGuide` 查看本地指南。

## 建工程时启用

把以下 Groovy 片段放进实际绘制 UI 的模组工程。已有 buildscript 就合并进同一块，并放在 plugins 前。使用解压的开发输入，ASM 9.9 从 Maven Central 取得，离线构建先为所用 Gradle 版本准备缓存。检查器和 ASM 只进构建脚本，不能装进 mods。启用这项检查无需提供前端设计契约。

~~~groovy
buildscript {
    repositories {
        maven { url = uri('/absolute/path/to/extracted-atomlib-input') }
        mavenCentral()
    }
    dependencies {
        classpath 'com.atom.lib:atomlib-frontend-checker:0.11.0'
        classpath 'org.ow2.asm:asm:9.9'
    }
}
// 保留原有 plugins 和游戏依赖
apply plugin: com.atom.lib.frontend.checker.RenderCheckPlugin
// 可选，只有风险项或未读到任何类才会因检查结果失败
atomlibRenderCheck { strict.set(true) }
~~~

在应用了 Java 插件的工程运行 `./gradlew atomlibRenderCheck`，也可以直接执行 `check`、`jar` 或 `runClient`。根据 main 和 client 的编译输出检查实际调用，包括方法引用。示例 A、B 默认启用提示。**只装 AtomLib 游戏包、仅执行 compileJava 或从 IDE 直接运行主类，都不会自动执行 Gradle 检查。** 建议把任务加入 IDE 的启动前步骤和 CI。自定义生产源集可追加 `atomlibRenderCheck { hostClasses.from(sourceSets.hud.output.classesDirs) }`。跨模块分别应用插件。若要检查旧包，可在独立工程把 hostClasses 换成 `hostClasses.setFrom(files('host.jar'))`。

| 输出 | 先核对什么 |
|---|---|
| AL001 | 在 MC 上下文新建了 SkijaRenderBridge。请用 MinecraftRenderBridge.openHost，已有 get() 可保留 |
| AL002 | 调用了平台单例的 close 或 releaseIfOpen。窗口只关自己的 RenderHost、图层及宿主资源 |
| AL003 | 直接调用 DirectContext.makeGL。需要 MC 上下文时在桥回调里借用，独立工具拥有自己的上下文可以单独评审 |
| AL101 / AL102 | 手动包装目标或提交。确认尺寸、代次、采样前时序和重复工作，不能直接删掉负责同步的提交 |
| AL103 | 找到读像素调用。先区分 CPU 图、用户导出、预热和每帧 GPU 回读。离屏合成优先直接采样纹理 |

AL001–003 是风险提示，静态扫描不能证明具体调用会在 MC 上下文执行。AL101–103 只列为线索。没有发现不代表所有路径都正确。默认不递归扫描依赖、内嵌 JAR、反射、运行时注入或 JNI。经 AutoCloseable 等接口间接关闭时，方法所有者可能已变。没有行号表的产物仅报告类和方法。检查器不能核对图层失效键是否包含全部输入，仍需做切换窗口、重载、缩放和同装测试。

## 哪些优化可直接获得

| 宿主画法 | 已获得 | 还需宿主做什么 |
|---|---|---|
| MinecraftRenderBridge.get() | 共享上下文、平台状态保护及桥内已有优化 | 自己安排 MC 批次与画面层次。手动包装离屏 Surface 的成本仍在回调内 |
| openHost + drawMain / drawGlTarget | 共享桥、宿主标签和生命周期。外部目标可按代次借用 | 检查 capabilities，目标重建前 releaseGlTarget，现代 GUI 在正确层预约 |
| GpuLayer / PaintCache | 命中可跳过重画，按宿主预算管理图层，提供复用及回退信号 | 分开稳定和变化内容，声明版本或不可变输入，随窗口释放。不缓存实时世界背景成品 |
| 布局、文字和控件族群 | 复用对应引擎、字体服务和控件时才有机会命中缓存 | 保持稳定实例和身份，主动使用自己的 HostDesign，避免每帧重建整页或共享全局状态 |

## 录一段可归因的操作

[开发期性能面板](performance-panel.md)可在浏览器里切换宿主，观察持续动画与静态区域的重画情况。以下命令用于查看文字摘要。

在本地开发 JVM 使用仓库中的 [JFR 配置](../../tools/render/atomlib.jfc)，替换为绝对路径。下面的录制会随正常退出写入文件。只需覆盖要比较的操作，单独记录首次打开和预热后重复打开。

~~~text
-XX:StartFlightRecording=settings=/path/to/atomlib.jfc,filename=screen.jfr,dumponexit=true
~~~

用 JDK 17 或更新版执行 `java tools/render/RenderReport.java screen.jfr`。新入口按宿主名、对象标识和目标路径分组。同名实例通过进程内标识辅助区分。旧接口显示 legacy，caller~ 为调用栈找到的第一处库外 Java 方法，可能落在包装层或显示 unknown。图层事件按操作与原因计数。Vulkan 批次单列提交和所有权异常，不套用 GL 计时。

- p50、p95 为单次桥调用的墙钟毫秒，其余时间列为累计毫秒，包含冷启动和失败调用。单帧可有多次调用。桥外的模型、布局、原版绘制和 GLSL 不在范围内。contextAttempts、rebuildAttempts、submitAttempts 均为尝试次数，失败调用也可能计入。各列之和不一定等于 total。
- painter 为回调范围，包含回调内调用的 AtomLib、Skija、手动提交及驱动等待。先把界面拆成固定输入和动态部分，比较保持同一目标、同一视觉条件下的绘制次数，再用 CPU 采样追到方法。
- state 为捕获、规范化、重置、恢复。rebuild 为目标包装重建。先看宿主是否反复切换目标、每个控件单开一趟或反复重建窗口。同一宿主连续画同一目标仍反复重建，优先查 AtomLib。
- submit 只计桥自己的提交。空绘制也高时对照驱动和同步等待。随画面复杂度增长时查像素面积、模糊、过度绘制和上传。GPU 耗时需要独立的 GPU 分析工具。
- 在相同尺寸和相同输入下，若每次都是 redraw，先看 revision、reload、预算和逐出原因。输入稳定、资源仍有效而未命中，再定位库的缓存判定。新旧版本比较需同一环境、相同脚本和画面核对，诊断开启本身有开销。

参考[共享桥与 GPU 图层](gpu-layers.md)、[宿主设计与材质](design-families.md)和[同装实测](../evidence/2026-12-13-host-tools/README.md)。
