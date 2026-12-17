# AtomLib 文档

AtomLib 为 Minecraft 模组宿主提供 Skija 绘制、Yoga 布局和可选控件。宿主仍负责自己的页面、业务状态和生命周期。

[公开下载](https://github.com/NoWordz/AtomLib-Mod/releases) · [问题反馈](https://github.com/NoWordz/AtomLib-Mod/issues) · [English](English.md)

[选型与接入规范](choosing-atomlib.md) · [标准页面与局部重绘](page-pipeline.md)

[开发期性能面板](performance-panel.md) · [独立宿主模板](../../templates/README.md)

## 你想做什么？

| 我想…… | 阅读 |
| --- | --- |
| 安装依赖、接入一个界面 | [快速开始](quickstart.md) · [开发环境](getting-started.md) |
| 在开发时查私建桥、定位绘制开销 | [接入检查与性能定位](render-check.md) |
| 理解库与宿主如何分工 | [架构与生命周期](architecture.md) |
| 使用按钮、滑条、弹窗与输入 | [控件与宿主接线](controls.md) |
| 处理字体、换行、图片与资源释放 | [文本与运行时](runtime.md) |
| 使用主题与默认皮肤 | [AtomDefault 与外观](design-package.md) |
| 共享宿主定义，隔离窗口状态 | [UI 族群、动效与局部视觉检查](design-families.md) |
| 隔离多个窗口、文本输入、虚拟网格与表格 | [会话与通用前端能力](sessions.md) |
| 接入背景模糊或原版物品图标 | [背景模糊](backdrop.md) · [物品图标](item-icons.md) |
| 构建、检查产物或排查问题 | [开发与排查](development.md) |

## 三条先知道

安装时选择与 Minecraft 版本和加载器匹配的 JAR。加载器要求、安装步骤和桌面原生库见 [兼容性表](../../README.md#兼容性)。发布包保留各自的依赖声明。

宿主负责转发输入并管理资源生命周期。
