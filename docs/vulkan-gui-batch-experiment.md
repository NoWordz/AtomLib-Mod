# Fabric 26.2 和 26.3 Vulkan GUI 批量提交实验

在完成 replacement 预约之后、原版可采样图层之前，调用实例方法 GuiTextureLayer.paintWithVulkanBatch(Runnable)。不调用此方法时继续使用原有绘制入口。OpenGL 及无模糊 Surface 的图层继续直接执行画笔。早期实验的包元数据为 0.8.2，整合候选使用 0.8.3。需要保留 0.8.0 兼容的消费者可在运行时探测这个可选方法，缺失时执行原画笔。

批次只接纳这一图层的私有 blur 和 overlay Surface，保留录制顺序、原生 GUI 层位置和原有三纹理 RGBA 合成。每个 Surface 在 Vulkan 原版 encoder 完成 acquire 后单独执行 Skija flush。有效分组末尾执行一次有结果检查的 Skija submit，然后把整组已借用图片转回 GENERAL，并将宿主归还命令提交。原版绘制只能在批次成功返回后消费已预约的纹理。

## 原生边界

- 同一层的 copyMainColor 只读主颜色目标，并写独立的 input 纹理。模糊画笔采样的是此前取得的独立 Skija 世界快照。两个临时 Surface 均不读或写该 input。允许这次复制保持在模糊和覆盖绘制之间。
- 纹理捕获、裸 Skija 上下文借用、独立录制、原生物品缓存重建、外部 vanillaPass、纹理清理和重新预约，执行前完成待提交的组。有别的图层或重复使用同一输出时先归还上一组。普通原生物品缓存命中不需要额外分割。
- 回调可正常记录 Canvas 和独立临时 Skija Surface。直接 GPU 工作经 vanillaPass 进入库，图层的待归还输出不应被重新采样或交给其他队列。画笔不直接 flush、submit 或读回共享 Skija 上下文。重叠批次会抛异常。
- 如果画笔异常而 flush 成功，仍按原生命周期提交并归还已开始绘制的输出，随后传播异常。flush 或 submit 失败时，放弃 Ganesh 的未完成工作后再尝试归还。放弃、原版 acquire 或归还提交本身失败时，后端拒绝继续绘制、退役或借出这些纹理。批次出口拒绝将这种状态作为完成，即使调用者已捕获内层异常。重新预约旧图层必须先通过旧后端的退役检查。若批次抛异常，调用者需要跳过本帧已预约的原版合成。

## 验证一组两个 Surface

在支持 Vulkan 的实际 26.2 和 26.3 客户端固定同一个目标、宿主 RGBA 和同一份画笔，分别执行原绘制和批量绘制。基本用例先取得世界快照，再绘制模糊、复制主颜色到 input 并绘制覆盖层。画面输入含不透明、部分透明及零 Alpha 带色，另用奇数 framebuffer。通过同一原版 GUI 层在合成后读回原始 RGBA。对照用例应另覆盖批次中途重新捕获、原生物品和窗口改尺寸。

JFR 中启用 com.atomlib.VulkanGuiBatch。匹配两个普通 Surface 的事件时，acquiredSurfaces、flushedSurfaces 与 returnedSurfaces 均为 2，skijaSubmitCalls 与 successfulSkijaSubmits 均为 1，hostHandoffSubmits 为 1，completed 为 true，ownershipUnresolved 为 false。GPU 验证层可检查归还后的原版采样。此事件统计实际执行的 AtomLib 提交调用及成功的宿主交接。

实际 Vulkan API 次数需另用驱动队列跟踪。两版 Minecraft 的 VulkanQueue.Submission 使用 vkQueueSubmit2KHR，当前 Ganesh 代码调用 vkQueueSubmit。可用 Vulkan API 捕获记录两个私有输出图像从 acquire 到 GENERAL 归还间的两个 API，并核对它们的顺序。捕获世界图像自身有独立提交，应在第一个输出 acquire 之前单独识别。Ganesh 遇到内部任务或渲染 pass 阈值也可自行 submit，因此 JFR 计数无法单独承诺重绘负载的实际驱动提交次数。 [Skija JNI](https://github.com/HumbleUI/Skija/blob/0.143.18/platform/cc/DirectContext.cc) · [Ganesh 调度器](https://github.com/google/skia/blob/da51f0d60ea2b14e845a823dc11b405dbeef42d8/src/gpu/ganesh/GrDrawingManager.cpp) · [Vulkan 队列调用](https://github.com/google/skia/blob/da51f0d60ea2b14e845a823dc11b405dbeef42d8/src/gpu/ganesh/vk/GrVkCommandBuffer.cpp)

## 本地检查

两端以离线 Gradle 执行 hiddenGlTest --tests com.atom.lib.client.render.VulkanLayerBatchTest、distributionJar 和 verifyArtifact。测试类纯 Java，覆盖拼批、重复和外部目标、原生边界、拒绝提交、未知所有权和归还故障。每端 7 项，无失败及跳过。安装件与 SHA-256 见 build/r3-vulkan-batching/artifacts.json。原生 Vulkan 像素、设备验证层及性能数据待独占 GPU 时段验证。

## 整合候选

`codex/r3-render-integrated` 同时提供原格式宿主颜色物化、模糊源限区、共享输入、Surface 复用、批量提交和留存 API。配对消费者在普通 Vulkan replacement 图层上并用限区模糊与批处理。快捷提示限区或留存预约通过独立的颜色复制和已检查提交。后端在 Skija 成功提交后才归还该批占用的纹理。无法确认归还时，不再借出相关 GPU 资源。

配对 AtomChat 分支仅在发现限区模糊入口时默认请求批处理。OpenGL 的索引绑定查询仍由 `-Datomlib.glscope.indexedTextureCapture=true` 控制，默认关闭。

额外的模糊源 Surface 复用保留为实验开关 `-Datomlib.experimental.vulkanBackdropSurfaceReuse=true`。此前分支分别核对了合并提交和额外的源 Surface 复用。合并提交的原生对照关闭了该复用。
