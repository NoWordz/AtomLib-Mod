# 静态底板与移动光标，录指令还是存像素

2026-12-13 上海时间 15:06:17–15:06:59。对应[前置库调研](../../ui-rendering-libraries.md)。仅用 AtomLib 本地实现对比四种策略，没有运行其他库。两套独立进程均正常退出，144 次完整 RGBA 比较通过，15,360 帧计时。没有修改产品代码。

## 条件

- Windows x64、RTX 5060 Laptop、617.42、JDK 21.0.8。隐藏 GLFW 窗口、OpenGL 3.3 Core，日志确认通过 LWJGL 创建 Skija 上下文。使用 [0.11.0 候选](../2026-12-13-atomlib-011/candidate/README.md) Fabric 1.21.1 安装包，实查 SHA-256 为 `c3405eb0cd7944d48f4526556dcac21325fe7a6f126ba5bdea5528bd2e62733a`。
- 按包内测试方式在独立上下文创建唯一的桥，使用包级 `openHost` 注入 DIRECT_GL 能力，随后走实际 `drawGlTarget`、`GpuLayer.update`、`isReady` 和 `drawInto`。游戏中仍由平台建桥。这组未测 MC 层次、旧宿主、GLSL 合成、Vulkan、显存峰值或独立 GPU 执行时间。
- 568×300 RGBA8 外部 FBO。完整不透明底板含 192 个圆角块、192 个半透明圆和 12 行 Arial 文字。版本变化交替底色。2×16 光标每帧移动。拆层时图层基础像素 681,600 字节。没有实时模糊、分数缩放、借图、物品或输入逻辑。底板透明叠加和动态字体需另验。
- DIRECT 每次直画底板和光标。PICTURE 按版本录底板指令，每帧回放再画光标。SPLIT 按版本保留底板像素，每帧在同一目标回调内贴图再画光标。WHOLE 把移动光标也放进层，所以每帧重画并再贴一次。四路每帧均进入目标回调，后两路在失效帧增加一次离屏绘制。
- 像素检查与计时分开。每种更新频率分别在 0、1、9、10、11、20、21、159 帧逐字节对照直画，候选绘制前先清成不同颜色。读回仅用于验证。每轮 48 帧预热、160 帧连续计时。每进程每场景轮换四次，让各路线各占一次每个位置。第二进程反转场景和轮内路线顺序。每轮均断言底板绘制函数调用数和 GL 错误状态。
- 批均摊是 160 帧总墙钟含批末一次 `glFinish` 除以 160。提交 p95 取本轮 160 个 CPU 墙钟值排序后第 152 个，包含计时区间内发生的等待。两种统计各取四轮中位数。没有逐帧等待结果，没有交换窗口缓冲。以下每对数为正序 / 反序，单位毫秒。CSV 内 `batch_ns` 和 `builds` 是整批值，重复写入每行。

| 底板更新 | 路线 | 每批画底板次数 | 批均摊 | 提交 p95 |
|---|---|---:|---:|---:|
| 固定 | DIRECT | 160 | 0.567 / 0.578 | 0.812 / 0.798 |
| 固定 | PICTURE | 0 | 0.539 / 0.496 | 0.748 / 0.668 |
| 固定 | SPLIT | 0 | 0.335 / 0.327 | 0.503 / 0.466 |
| 固定 | WHOLE | 160 | 1.014 / 0.957 | 1.305 / 1.202 |
| 每十帧 | DIRECT | 160 | 0.511 / 0.516 | 0.681 / 0.691 |
| 每十帧 | PICTURE | 16 | 0.518 / 0.522 | 0.742 / 0.690 |
| 每十帧 | SPLIT | 16 | 0.347 / 0.364 | 0.824 / 0.885 |
| 每十帧 | WHOLE | 160 | 0.849 / 0.826 | 1.116 / 1.109 |
| 每帧 | DIRECT | 160 | 0.476 / 0.610 | 0.663 / 0.852 |
| 每帧 | PICTURE | 160 | 0.500 / 0.747 | 0.693 / 1.034 |
| 每帧 | SPLIT | 160 | 0.863 / 1.322 | 1.232 / 1.821 |
| 每帧 | WHOLE | 160 | 0.847 / 1.066 | 1.137 / 1.415 |

固定时 SPLIT 比直画批均摊低约 41% / 43%，每十帧更新低约 32% / 29%，后者提交 p95 两轮都更高。每帧更新直画占优。反序的每帧 SPLIT 有一批高达 4.897 ms，原样保留，原因未知。PICTURE 在固定内容下省去了 Java 重建，仍需回放和栅格化。这里不据小差异给 Picture 设自动切换阈值，也不能推算游戏 FPS。

## 复现和复算

[源码](RecordingProbe.java) · [正序数据](forward.csv) · [反序数据](reverse.csv) · [运行摘录](runs.txt) · [复算脚本](summarize.py)。两次运行的 Java 源文件仅有下列两处顺序改动和末尾空行。首轮日志的系统语言前缀有乱码，摘录保留时间、GL、断言和完成行，去掉本地化前缀。使用上面的 JDK、Windows Arial、候选 JAR 和[同一组依赖](../2026-12-13-atomlib-011/README.md)构成 `$cp`，不另加 skija-windows。每次在新的空目录运行，`$evidence` 指向此处的绝对路径。

```powershell
$src = Get-Content -Raw -LiteralPath "$evidence/RecordingProbe.java"
# 仅反序时运行下一行
$src = $src.Replace('new int[]{0,10,1}', 'new int[]{1,10,0}').Replace('routes[(r+j)%routes.length]', 'routes[3-(r+j)%routes.length]')
$src | Set-Content -Encoding ascii RecordingProbe.java
javac -proc:none -cp "$cp" -d . RecordingProbe.java
java "-Duser.language=en" -cp ".;$cp" com.atom.lib.client.render.RecordingProbe
python "$evidence/summarize.py" recording.csv
```

在本目录执行 `python summarize.py forward.csv reverse.csv` 可直接复算表格。
