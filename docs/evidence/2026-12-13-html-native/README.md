# FF 草稿原生转换实验记录

[调研与解释](../../html-native-research.md) · [交互对照](index.html) · [实验源码](../../../tools/html-native/) · [实施与后续方案](../../superpowers/plans/2026-12-13-html-native.md)

2026-12-13 上海时间，Windows x64、Edge 159.0.4402.55、JDK 21.0.8、RTX 5060 Laptop、驱动 617.42、隐藏 OpenGL 3.3 Core。AtomLib main `14c5c0a` 加本地 0.11.0 候选。FF `8f034db5` 加本机工作区，只读。使用 [0.11.0 候选](../2026-12-13-atomlib-011/candidate/README.md) Fabric 1.21.1 安装包，SHA-256 `c3405eb0cd7944d48f4526556dcac21325fe7a6f126ba5bdea5528bd2e62733a`。浏览器和原生输入分目录，网页 PNG 未进入 Java 绘制。工具使用包级测试入口，仅供开发机，不是已上线的宿主 API。

## 交付清单

| 检查 | 记录 |
|---|---|
| ApricityUI | [4 个 Modrinth 附件与 9 个固定提交源码链接](apricity.json)。附件逐个检查 SHA-512 和大小，源码比对 Git blob。没有运行这些模组 |
| FF 历史 | [两套各 19 张整页记录](history.json)和[原评分器复算的 15 项动画与原 78 项布局差值](ff-motion.json)。原始材料位于 Framefolio 的 docs/evidence/atom-ui。本轮未进入 MC |
| 开发期提取 | [6 种视口的文件摘要、裁剪和节点](reference/index.json)与[示例指令](inputs/settings-375-off.json)。每个样本 24 条指令，控制减少动态效果开关。滚动容器内取可见卡片和阴影边距，两个状态使用同一矩形 |
| 静态 GPU | [依赖](dependencies.json) · [运行日志](run.txt) · [12 组指标](metrics.json) · [独立复跑和错误用例](audit.json)。375、513、667、800、1187、1440 各两张。每张首次绘制和复用合成 RGBA 相同。12 张重放 PNG 与上次相同 |
| 布局 | [CSS 参数](layout/styles.json) · [网页几何](layout/geometry.json) · [原生结果](layout/layout.json) · [600 项原始差值](layout/layout-errors.json) · [另外 24 项托盘重建](layout/derived-dock.json) · [六份 FF 源文件与依赖摘要](layout/dependencies.json) |
| 动画 | [关键帧和场景](motion/motion-inputs/375.json) · [浏览器](motion/motion-web/375.json) · [Java](motion/native/375.json) · [66 组对照](motion/results.json) · [运行日志](motion/run.txt) · [依赖](motion/dependencies.json) · [独立复跑和错误用例](motion/audit.json) |
| 可视化 | [对照页](index.html)在本地 Edge 中逐项加载并解码 18 组选择的 78 对 PNG，核对 SSIM、时间切换、慢放、差值模式和 375 px 宽页面。差值模式用 CSS 放大显示，计分只用原 PNG |

## 复现

PowerShell 7，项目根目录执行。JDK 21、Python 3.12.10，Python 包为 playwright 1.60.0、numpy 1.26.4、Pillow 12.2.0、scikit-image 0.26.0。需要 Windows 的 Segoe UI、Microsoft YaHei、SimSun、Consolas。离线 Gradle 缓存含 LWJGL 3.3.3 的 core、glfw、opengl、yoga 和 Windows natives，Gson 2.11.0、Skija shared 0.143.18、types 0.2.0、annotations 24.1.0。JNI 仅用安装包自带版本。以下命令使用新的输出目录，不改证据文件。只对可信本地样稿运行，浏览器会执行草稿脚本。

```powershell
$ErrorActionPreference = 'Stop'
$t = 'tools/html-native'
$e = 'docs/evidence/2026-12-13-html-native'
$ff = 'D:/Framefolio'
$sketch = "$ff/framefolio-sketches"
$old = "$ff/docs/evidence/atom-ui"
$jar = 'build/v011-main/candidate/atomlib-Fabric-1.21.1-v0.11.0.jar'
$jdk = 'C:/Program Files/Microsoft/jdk-21.0.8.9-hotspot'
$r = (New-Item -ItemType Directory -Path ("build/ff-check-" + [guid]::NewGuid())).FullName
python -B "$t/compare.py" --history $old --out "$r/history.json"
& "$t/replay.ps1" -Jar $jar -Jdk $jdk -Fixtures "$e/inputs" -Run "$r/draft"
python -B "$t/compare.py" --capture $e --native "$r/draft/native" --history $old --out "$r/static.json"
& "$t/replay.ps1" -Mode Motion -Jar $jar -Jdk $jdk -Fixtures "$e/motion/motion-inputs" -Run "$r/animation"
python -B "$t/score_motion.py" "$e/motion" "$r/animation/native" "$r/animation.json"
& "$t/replay.ps1" -Mode Layout -Jar $jar -Jdk $jdk -Fixtures "$e/layout" -Framefolio $ff -Run "$r/yoga"
python -B "$t/layout.py" "$e/layout" --compare "$r/yoga/layout.json"
```

以上 Draft 和 Motion 可以只用存档输入运行。无 FF 仓库时略过历史和 Layout 命令，并在静态评分中去掉 `--history $old`。若要从 HTML 重新开始，将下方三个输出路径分别替换上方的 `$e`、`$e/motion`、`$e/layout` 作为提取与评分的输入，仍使用独立 Run 目录。

```powershell
python -B "$t/extract.py" $sketch "$r/live"
python -B "$t/motion.py" $sketch "$r/live/motion"
python -B "$t/layout.py" "$r/live/layout" --sketches $sketch
```

历史动效以 FF 的 `tools/album_probe/score_motion.py` 原文件执行。为防止写 FF，在临时目录复制该文件，配置同目录 `reference_paths.py` 中的 ROOT 指向临时目录，将旧证据 `web/tracks.json` 和 `motion/motion.jsonl` 分别放到 `build/atom-ui/web-motion/` 和 `build/atom-ui/motion/report/`，执行 `python -B score_motion.py motion`。本次结果与原 15 项 JSON 解码后完全相同。历史几何只复核 78 条记录的差值运算，当前布局是单独重跑的 600 项。

## 计分范围与审查

- 使用未缩放原图，三通道 RGB，`structural_similarity(channel_axis=2, data_range=255)`。MAE 是每通道平均绝对差，范围 0–255。动画按原时刻比较，不做时间对齐。GPU 读回仅发生在合成完成后的测试断言和输出。没有把验证时的读回速度当作实际游戏性能。
- 翻页在 375×812 和 1440×900 分别采 15 帧，0–490 ms。主分数 `whole` 包含旧图库、页边和新卡片的**固定区域**，分别 351×358、768×420，未包含窗口其余部分。`exposed` 是右侧已露出的新页，仅作诊断。另对 F2 的两个方向各采 9 帧，0–250 ms，`toggle` 为 38×22 控件含四周 4 px。对比网页当前模板选择后的真实切换。静态的减少动态效果开关与动画的 F2 开关是两个控件。
- [旧页尚未绘制的首轮结果](motion/before.json)在 120 ms 起另有 12 张翻页截图每尺寸。最终补齐 0、45、75 ms。两次采集对同一草稿的 60 张公共网页帧中有 9 张字节不同，实查最大通道差 2。报告引用的 375 宽 120 ms 参照字节完全一致。初轮的原生图可从关键帧 JSON 副本去掉 gallery 字段后复现。取消旧页只是负面对照，不参与最终验收。
- 独立主审看过绘图、时间线、矩阵方向、资源作用域和正式 GLSL 链路。发现 Python 半像素取偶与 JS 四舍五入不同，改为生产端统一吸附并删掉接收端宽松匹配。对最终版本各跑 6 个静态和动画负例，覆盖未知操作、格式、尺寸、资源、贝塞尔、时钟、目标坐标、变换栈与渐变顺序。重复运行 12 张静态及 66 张动画 PNG、2 份轨迹均逐字节相同。早期提取检查误用 document.devicePixelRatio，已改为 window.devicePixelRatio 并重新采集。
- 边界包括按 FF 结构手写的选择器、图标、渐变与原图裁切，受支持的标签、字体组合、双关键帧和具体旋转形式有限。未做通用 CSS、脚本解析、动态换肤、任意语言排版或整个 FF 的迁移。两端的减少动态效果静态状态有图像对照，减少动态效果下取消滑块移动仅核对网页，未单测原生策略。未验证新实现的弹簧中断、键盘、IME、叙述器、游戏输入、Vulkan、光影和跨系统表现。无产品行为修改、部署或发布。
