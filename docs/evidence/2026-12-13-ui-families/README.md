# AtomLib 0.11.0 宿主设计与局部视觉复核

2026-12-13，本地主线 `14c5c0a` 加未提交工作区。只修改 AtomLib，不部署或发布。开发接入见[族群与材质](../../wiki/design-families.md)。本轮候选位于 `build/ui-families/candidate`。之前的 `build/v011-main/candidate` 为较早的 GPU 阶段，上传或集成时不能混用。

## 不让全图分数掩盖边缘差异

使用 FF 已存档的 375×812 原网页及两张真实游戏帧，保留原始坐标和尺寸。两侧背景与底部游戏专用操作不同，整张图差异最大的窗口落在游戏专用操作附近。只查总分或只看差异最大的几个方块，都会漏掉顶部。增加按 DOM 节点、可见矩形和四边逐项检查。评分使用 scikit-image RGB SSIM，data_range 255。另计 RGBA 不同像素数、最大通道差、透明度和平均绝对差。小于 7 像素的边无法按同一窗口计算 SSIM，保留像素差和未评分标记。

| 由 DOM 自动生成的区域 | [调整前](before-settings-375.html) | [调整后](settings-375.html) |
|---|---:|---:|
| `.nav-button[2] / top`，50×8 | 93.885% | 99.961% |
| `.sidebar[0] / bottom`，351×8 | 79.889% | 99.642% |

[调整前局部](before-edge.png) · [调整后局部](after-edge.png) · [实时取样](inspect-live.png) · [前数据](before-settings-375.json) · [后数据](settings-375.json)

`--min-edge-ssim 0.999` 作为诊断试验，对调整前帧的 84 条可评分边报告 76 条低于该线，含上述两条。这是[预期失败用例](diagnostic-tests.json)，不代表 76 个独立缺陷，也不把 99.9% 设为所有宿主默认门槛。`--exact` 检查原像素，RGB 相同仍可能有 Alpha 差异。五个自动用例覆盖高全图分数下的小块偏差、跨分块、Alpha、无效尺寸与 DOM 边缘。附加核对三份本地 HTML 能切换区域、读坐标和 RGBA。实时选择器曾选到按钮内文字，已改为定位最近的语义控件，并在真实页面核过坐标、Esc 清理和页面矩形。

## 新库本身的绘制结果

[GPU 对照](probe.html) · [原始图](selected-tab.png) · [逐区数据](probe.json) · [日志](run.txt) · [输入摘要](dependencies.json)

Windows x64，RTX 5060 Laptop，617.42，JDK 21.0.8。使用最终 Fabric 1.21.1 安装包，隐藏 OpenGL 3.3，原生库走 LWJGL。SurfaceProbe 仅实现设置页签、部分皮面和纸面，取自原 CSS 的重复纹理单独输入。没有将网页参照作为画面输入。使用 SurfaceStyle、GPU Skija、GpuLayer 和正式 GLSL 合成，首次和复用帧 RGBA 逐一相同。验证阶段读回，未再上传。

- 整个选中页签 50×45，99.9909%。122 个纯绿色像素位置全部一致，仍有 185 个不同像素，最大通道差 15。
- 页签顶部 50×10，99.9733%。皮面阴影 39×9，99.7906%，最大通道差 2。选中页下沿 42×9，逐像素一致。这些区域由[显式坐标](material-regions.json)指定，和上面的自动 8 像素边不同。
- 探针没有绘制整个 FF。若拿其整张透明画布与 FF 整屏比较，RGB SSIM 为 71.95%，不能把单个页签的结果当作整页达标。测试未安装或运行 ApricityUI，无法报告其 SSIM。ApricityUI 的[原生引擎与 iframe 分工](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/docs/en/guide/webview.md)说明共享 HTML 不代表共享全部渲染步骤。

## 宿主与真实客户端

- [浅色窗口](family-light.png)和[深色窗口](family-dark.png)通过独立 Maven 消费者运行。用相同族群、角色、节点名验证切换一方不改变另一方。库中没有按宿主名注册的全局可变样式表。
- [游戏输入脚本](game/Regression.java) · [运行与成品摘要](game/run.json) · [观测](game/observed.txt)。17:58，隔离 Fabric 1.21.1，旧 AC、FF 仅同装。由测试模组打开示例 A 的 `familyScreen`，从同一套命名创建两个独立设计对象。依次点按首窗口的主题按钮和开关，切至另一个窗口，最后重开首窗口。首方定义版本 2，另一方 1。关闭窗口释放输入和原生资源，进程返回 0。
- [初始](game/light.png) → [切主题](game/dark.png) → [开关开启](game/dark-on.png) → [另一个窗口](game/sibling.png) → [重开](game/reopened.png)。检查开关轨道和滑块实际像素，第二个窗口保持浅色，首方重开保持深色且控件状态独立。初始与另一窗口顶端右侧 320×64 区域不同，其余一致。深色按键焦点造成首次与重开的按钮区域不同。启动有原有资源包、AC 字体许可文件路径及世界标签告警。未测两个真实业务模组主动接入新 API、整合包、Vulkan 游戏、其他系统或长期显存。
- [构建统计](checks.json)覆盖 463 项公共测试。八端均 build、publishToTestRepository、verifyArtifact、hiddenGlTest、hiddenGlBrokenShaderTest 通过；1147 项中 1139 通过，8 个按条件跳过同一个备用上下文微基准。6 个 A/B 模组示例、3 个独立段落消费者、缺 ICU 负例通过。安装包校验包含新增类，和 Maven ZIP 内八个主件逐字节一致。
- 同一位子代理按材质、曲线和 GPU 缓存顺序实施并独审主代理的 UI 族群；主代理审查其渲染代码并独立验证成品。修正了同 ID 重新测量、弹窗所有权、复用几何时文案刷新和窄容器裁剪。前三项先复现失败，后复测通过，窄容器补像素检查。`FamilySessionTest` 共 7 项通过。首轮 Gradle 检查器任务名误用物理目录，已用实际项目 `:frontend-checker:test` 完整重跑。没有对这轮新增接口重新做整帧性能对照，不能沿用早期图层降幅。

## 复现

PowerShell 7，在 AtomLib 根目录执行。与[原实验](../2026-12-13-html-native/README.md)相同的 Windows 依赖。FF 仓库只作本地参照。HTML 和 JSON 路径使用新的输出目录。

```powershell
$t = 'tools/html-native'
$e = 'docs/evidence/2026-12-13-ui-families'
$ff = 'D:/Framefolio/docs/evidence'
$r = (New-Item -ItemType Directory -Path ("build/inspect-" + [guid]::NewGuid())).FullName
$jar = 'build/ui-families/candidate/atomlib-Fabric-1.21.1-v0.11.0.jar'
$jdk = 'C:/Program Files/Microsoft/jdk-21.0.8.9-hotspot'
& "$t/replay.ps1" -Mode Material -Jar $jar -Jdk $jdk -Fixtures "$e/material" -Run "$r/gl"
python -B "$t/inspect_pixels.py" "$ff/atom-ui/web/settings-375.png" "$r/gl/native/selected-tab.png" --regions "$e/material-regions.json" --out "$r/gpu.json" --html "$r/gpu.html"
python -B "$t/inspect_pixels.py" "$ff/atom-ui/web/settings-375.png" "$ff/album-polish/before-settings-375.png" --layout "$ff/atom-ui/web/settings-375.json" --regions "$e/regions.json" --limit 12 --out "$r/before.json" --html "$r/before.html"
python -B "$t/test_inspect_pixels.py"
./gradlew.bat --offline --no-daemon -PatomlibTestFont=C:/Windows/Fonts/msyh.ttc :core:test :runtime:test :ui:test :frontend-checker:test
```

诊断与控制策略分开。没有传阈值时只报告。显示 100% 的舍入值也不代表 RGBA 相同。细小边缘差异优先检查圆角、阴影扩展、纹理原点和半像素取整，再看曲线、字形回退和合成阶段。
