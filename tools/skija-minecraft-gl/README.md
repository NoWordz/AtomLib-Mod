# 官方 Skija 与 Android GL 适配

执行 python tools/skija-minecraft-gl/prepare_release.py --output build/official-gl，设置 ATOMLIB_OFFICIAL_SKIJA 为输出目录的绝对路径，再使用各平台 verifyArtifact。已准备的本地输入可用 --offline 复用。安装包不读取 skija 后端偏好，不编译 Skija，也不需要补丁 DLL。旧实验脚本仅作历史参考，不在构建链中。

Windows 提取经 SHA-256 验证的官方 JAR 中的 DLL 与 ICU；其他平台按原生清单下载。Linux 与 macOS 使用原版桌面 ZIP，Android 使用原版 JAR。仅 Android 且启动器配置 org.lwjgl.opengl.libname、AtomLib 自己加载已校验的库时才尝试适配。宿主库不动。参考 MuoniumPlayer 的 Apache-2.0 实现，来源见 NOTICE。仅对唯一匹配的已加载文件、可识别的非执行数据页、完整可解析的 GL/EGL 接口执行重定向。部分入口不可用时保留原始调用并记录原因；更新页失败中止准备。

桌面测试：安装 JAR、内嵌依赖、LWJGL core/GLFW/OpenGL 及本机 natives 放入类路径，编译 SkijaModeProbe.java 和 SkijaGlSmoke.java，运行 com.atom.lib.client.render.SkijaModeProbe <隔离游戏目录>。macOS 加 -XstartOnFirstThread，Linux 无显示器用 xvfb-run。探针验证实际加载摘要和 FBO 像素，不启动游戏。

共存回归：编译 tools/native-probe/SkijaCoexistenceProbe.java，每组用独立 JVM 运行 com.atom.lib.natives.SkijaCoexistenceProbe <host|race|old> <隔离游戏目录>。host、race 需要在类路径上追加对应平台的 0.143.18 官方原生 JAR；old 将 0.143.17 的 skija-shared 放在类路径首位，预期 AtomLib 在加载自己的 JNI 前拒绝不兼容的 Path 接口。此检查无法鉴定已经被外部加载的 JNI。Android 只替换已确认属于系统 GLES/EGL 的入口，复用目标相同的入口，遇到未知来源整组不写。加载锁只对共享同一个 Library.class 并使用同步加载入口的参与者有效。
