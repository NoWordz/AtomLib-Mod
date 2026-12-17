# 模糊与多宿主实验记录

2026-12-13，上海时间。对应[调研结论](../../atomlib-0.11.0-research.md)。本目录是独立实验，未加到构建或客户端。测试 Windows x64、Microsoft JDK 21.0.8、LWJGL 3.3.3、Skija 0.143.18、OpenGL 3.3、NVIDIA RTX 5060 Laptop 617.42。直接调用 Fabric 1.21.1 的 AtomLib 0.10.0-hotfix 安装包中的低层类，无游戏、无其他 mod、无交换缓冲。安装包 SHA-256 为 `CA9CACD003213D5BD6D8414472D61A2DA8766F536E1864F5E1EB79B03DD6CC82`。独立进程没有 MC 平台单例，探针自己建立唯一桥来模拟它，不能把这段初始化复制进宿主。

## 一座桥与两座桥

[OwnerProbe.java](OwnerProbe.java) · [13:17 的原始结果](owner.txt)。默认和关闭 LWJGL 解析各一个进程，退出码 0、0。每个进程各试主目标先、离屏目标先。两个带不同命名空间的运行时、同一原生上下文、两个 RGBA8 FBO。四组都拒绝第二个 owner，异常文本逐字核对。第一座桥仍可用，在 128×64 与 60×42 之间交替绘制 8 轮，逐像素读回两个目标；再在主帧回调内包装离屏 Surface、单独提交、确认主目标未改。第一座桥关闭后，第二座可以取得所有权。全部通过。

这覆盖相同类加载器内 AtomLib 自身的互斥规则。未模拟任意第三方自行创建 DirectContext、跨类加载器的副本、不同平台桌面或游戏实际退出时序。轮换底层目标可能触发重建，本例只查正确性。

## 模糊试验

[BlurProbe.java](BlurProbe.java) · [13:13 日志](run.txt)与[原始数据](times.csv) · [13:17 重复日志](repeat.txt)与[原始数据](repeat.csv)。两个不同 JVM 各测四种尺寸，各做正序和逆序。每个分组预热 45 次，采 120 次 CPU 墙钟，再单独采 120 次 GL_TIME_ELAPSED。两份 CSV 各 4800 行，合计 9600 个 CPU 和 9600 个 GL 样本。同一行仅为两轮独立采样的相同序号，不能相加、相减或当同一帧分析。计时前完成纹理初始化、像素对照。glFinish 只隔开采样阶段，查询结果在每组结束后收取。未采游戏整帧。

| CSV 组 | 工作 |
| --- | --- |
| front | 一次 drawFrame 画半透明圆，代表最小前景 |
| split | 先多一次空 drawFrame，再走 front。只考察额外一次进出的代价 |
| hybrid | 成品 BackdropRenderer.render，从独立源 FBO 抓取、四轮滤波、边缘覆盖与合成，随后 front |
| direct | 直接采同一源纹理，使用成品 fullscreen.vert 和 kawase.frag、一次 captureBackdrop、两张临时纹理、第四轮写目标，再走 front。只适用于探针已知状态，省去抓取和独立合成 |
| sk | 同一源纹理在计时前借为 GPU Image。一次 drawFrame 内四轮 SkSL，三张可复用 GPU Surface 和中间快照，第四轮直接写目标，再画相同圆 |

源为固定不透明 RGBA8 测试图，按坐标与固定种子生成。线性采样、边缘钳制，半径 8，四轮对角偏移 0.5、1.5、2.5、3.5 像素，各四次采样。direct 和 sk 比较的是两种**接法**，含不同的状态保护、临时面、包装与提交成本，不是独立编译器比赛。两条路径都不需要业务像素往返 CPU。没有驱动 API 跟踪，不能据此排除驱动内部搬运。front 和 split 重复画圆，未每帧重置底色。其他组每次重新计算固定源，不包含动态生产者、旋转、重载、遮挡、UI 文本或背景有效期判断。

### 逐字节核验失败

两轮均保留严格断言，全部采样完成后报告失败。重复进程退出码 1，首轮也以相同 AssertionError 终止。下表是每次运行的结果。直滤误差计 **RGBA 字节**，并非像素个数。productionInterior 是正式合成去掉最外一圈对比 sk 的额外定位检查，完整图差异也始终记录。

| 物理尺寸 | direct 对 sk 不同字节 | 最大通道差 | productionInterior 不同字节 | hybrid 对 sk 全图 RGB 不同字节 / 最大差 |
| --- | ---: | ---: | ---: | ---: |
| 256×96 | 0 | 0 | 0 | 1399 / 38 |
| 960×540 | 19 | 1 | 19 | 6347 / 38 |
| 1920×1080 | 73 | 1 | 73 | 12443 / 36 |
| 1024×512 | 18 | 1 | 18 | 5482 / 38 |

全部 Alpha 差为零，输入和目标原本都不透明。日志 220 是两类比较相加，不能解读成单幅图 220 个错点。正式合成的 [composite.frag](../../../platforms/shared/src/main/resources/assets/atomlib/shaders/backdrop/composite.frag) 即使 radius=0 也对边缘做 smoothstep，直接滤波没有这步。剩余 ±1 的具体原因未定，不能宣称量化误差已定位，也不能宣布等价替换成功。下一步应逐轮读回诊断，定位首次偏离，检查坐标、精度、取整和边缘；诊断与计时继续分开。更早的探索曾遇到 Path 导入歧义，改为显式导入；JDK 25 提示 LWJGL JNI 版本警告，以上均改用目标 JDK 21 完整重跑。

### 时间，微秒

下表每格是四组各自 p50 的最小至最大值。邻近秩排序第 60 项为 p50，第 114 项为 p95。分组由 CSV 复算。跨进程 CPU 波动很大，按同一进程、尺寸和顺序配对看方向。

| 尺寸 | direct CPU | sk CPU | direct GL | sk GL | hybrid CPU | hybrid GL |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 256×96 | 439–677 | 320–544 | 13.3–13.5 | 14.2–14.4 | 665–1270 | 18.7–19.2 |
| 960×540 | 466–806 | 363–559 | 42.6–42.9 | 43.8–44.3 | 737–1297 | 58.3–58.7 |
| 1920×1080 | 369–677 | 257–460 | 132.7–139.9 | 139.7–145.2 | 535–1049 | 180.3–189.6 |
| 1024×512 | 348–739 | 243–463 | 42.7–42.9 | 44.1–44.4 | 525–984 | 58.4–58.8 |

- 16 对里 direct 的 GL 中位时间均略短，sk 的 CPU 墙钟中位时间均更短。1080p 对应差值分别约 3–11 µs 和 63–231 µs。独立数据不能相减得到净收益。
- 1080p 的 split 比 front 多约 209–391 µs CPU 中位时间，两者 GL 中位时间都在 2.7–2.8 µs 附近。空回调不是免费操作，但此差额包含整个入口，不能都归到某一个 glGet 或 flush。
- 1080p direct / sk 的 CPU p95 范围分别为 496–1038 / 336–677 µs。**GL p95 异常长**，分别为 2559–5909 / 1320–3518 µs。按 [ARB_timer_query](https://registry.khronos.org/OpenGL/extensions/ARB/ARB_timer_query.txt) 这是 GPU 时间线上两端之间经过的时间，可能包含中间供给断档。没有足够证据把长尾归因于 shader、驱动或调度。需要实际帧的 GPU 时间线以及无探针整帧对照。

## 复跑

在空的独立临时目录中使用 JDK 21，传入本目录源码的绝对路径。以下 `$cp` 指用分号分隔的 Windows classpath，包含上述安装包、skija-shared 0.143.18、io.github.humbleui types 0.2.0、JetBrains annotations 24.1.0、LWJGL 3.3.3 的 lwjgl、lwjgl-opengl、lwjgl-glfw 及各自 natives-windows。使用安装包自带的私有 Skija JNI，不引入额外 skija-windows 包。不要在证据目录原地重跑，程序会写入当前目录的 times.csv。

```powershell
javac -cp "$cp" "$src/BlurProbe.java" "$src/OwnerProbe.java" -d .
java -cp ".;$cp" OwnerProbe
java "-Datomlib.skija.useMinecraftGl=false" -cp ".;$cp" OwnerProbe
java -cp ".;$cp" BlurProbe
```

首次完整采样另带 `--enable-native-access=ALL-UNNAMED`。第二次用新进程，日志设英文。测试在私有窗口运行，像素差异使 BlurProbe 非零退出，仍保留数据。运行时没有启用游戏或部署。
