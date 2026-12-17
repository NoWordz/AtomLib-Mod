# API contracts

> 2026-11-01 本地候选新增可选 `ui/controls`：Slider、Toggle、单确认窗与 UiSession，合同见 [controls](wiki/controls.md)。下文 foundation 描述仍对应公开 beta3；选择候选控件时手势／焦点／模态归库，业务与页面结构归宿主，原始路径保持。release 在回调前已结束 capture，允许业务同步 open/close/setControls。

> 独审修订：ControlSkin.modalDialogStyle(Viewport)拥有模态外层规格，通用会话不依赖 AC。绘制和命中均按 PresentationFrame 层序。卡片内非按钮区域仅吞事件；普通取消隔离 held-key 尾序列，窗口失焦由适配器清空物理跟踪，详见控件合同。

`core` is platform-free: immutable geometry, layout trees/snapshots, input
records, capture dispatch and frame-clocked springs. `runtime` owns Skija
resource scopes, host fonts and text measurement/painting, images, CPU render
sessions and the backdrop blur helper. `ui` supplies the native Yoga layout
engine and presentation frames, plus the optional
`com.atom.lib.design.atomchat` package.

`ScreenInputAdapter` (also `core`, no Minecraft types) turns screen-style
pointer callbacks into `InputDispatcher` calls: `press`/`drag`/`release`
(double coordinates, int button) return true only when the dispatcher
consumed the event, `scroll` routes wheel events to a host `ScrollHandler`
instead of the dispatcher (scroll is not a `PointerEvent` type), and
`removed()` ends an active gesture with a cancel, never a release. Loaders
only differ in their scroll callback arity (one delta on 1.20.1, horizontal
plus vertical on 1.21.1); the adapter and the recipe in quickstart cover all
three. Hit testing stays with the host's `HitTester`, capture with the
dispatcher, and reactions with the `PointerTarget`s.

The raw foundation path leaves page trees, interaction and business state to
the host. The local candidate additionally offers the optional `controls`
package described above: it owns only the three controls' gestures, focus and
single confirmation lifecycle. It adds no generic scroll, view-host, shell,
router or devtools layer; hosts still own page composition and business state.

Layout and drawing must run on the thread that created `YogaLayoutEngine`;
native Yoga trees are never exposed. All painting, clipping and hit testing
consume the same `LayoutSnapshot`/`PresentationFrame`. Identical node IDs in
separate engines do not share state. A closed engine rejects further layout
work, and close is idempotent on the owning thread.

`LayoutStyle` stays a single flat record with wither methods and the
`column()`/`row()` factories. Per-edge spacing uses the `Edges` record
(top/right/bottom/left, finite values, negatives legal): `margin(Edges)`
accepts negative edges (Yoga allows them) and stacks with the container's
`gap`; `padding` is an `Edges` field with the old uniform `padding(float)`
and `spacing(float,float)` kept as sugar. `aspectRatio(float)` follows Yoga's
width/height ratio when exactly one dimension is definite; 0 disables it.
Cross-axis and main-axis alignment map onto Yoga's `alignItems` and
`justifyContent`: `Align` defaults to STRETCH and `Justify` to FLEX_START,
both matching Yoga's own defaults (pinned by measured-coordinate tests).
Absolute positioning and relative offsets remain unsupported by design —
screens needing absolute coordinates draw them in the render layer.

`FontRegistry`, `TextService` and the design package's host inputs are borrowed
from the host. The host owns those resources and closes its layout engine and
text/font resources before the runtime. Theme changes do not replace borrowed
service identities.

For Minecraft rendering, `SkijaRenderBridge` owns one DirectContext per GLFW
context. Normal drawing uses `drawFrame`; Minecraft content uses `vanillaPass`;
raw resource preparation uses the synchronous `withFrameAccess` or
`withContext` lease. Objects returned by a lease are borrowed only for that
callback. Closing a layout engine or host resource scope never closes the
shared render bridge. Only AtomLib's loader shutdown hook calls
`MinecraftRenderBridge.releaseIfOpen()` on the render thread before GL context
destruction. A mod closes its own RenderHost, never the platform singleton.
See [host integration](wiki/render-check.md) for build checks and tracing.

`com.atom.lib.design.atomchat` provides `UiTokens` (sizes, radii, shadow
constants and colour derivation), `SkiaDraw` (rounded rectangles, shadows,
edges, rings, images, blur and clipping), `UiCards` (card and float surfaces)
and `AppIcons` (icon path data). Direct drawing can pass an immutable
`DesignHost` to colour and geometry tokens, and pass an instance-owned
`Design.RippleSink` to `UiCards.drawCard`. For stateful UI, use an
`AppearanceSession` per window. Existing binaries using `Design.host` and
`Design.rippleSink` still read and write the process-wide compatibility state.
See [design package integration](wiki/design-package.md).

`BackdropBlur.draw` accepts an already captured `Image`, a destination, sigma
and fallback colour. Capture stays with the platform bridge. It does not read
the default framebuffer or claim HDR/multisample support.


### 可组合模态生命周期

`open(ModalDialog, Consumer<ModalCloseReason>)` 打开单层模态，`closeModal` 在无活动模态时幂等。关闭原因区分完成、取消、宿主关闭、失焦和坐标尺度变化。正常关闭后退场期间继续隔离底页；失焦、宿主关闭、坐标尺度变化和抛异常的关闭回调会释放会话所有权。焦点与滚动使用成功绘制的几何，画布保存栈在异常时恢复；不要缓存上帧布局来命中新的内容。保留已有 `ConfirmationDialog` 接口。

## Managed UI resources

A protocol 2 project can opt into resource admission with the reviewed configuration
`managedUiRoots=assets/example/textures/gui;assets/example/font`. Each entry names
a resource-root-relative subdirectory under `assets/<namespace>/`. Every file
under the listed roots needs an approved `resource.<path>=<SHA-256>` entry.
The ordinary Gradle source check inventories the configured production resource
roots. Production archive tasks also inspect the files they actually packaged in
the same directories and compare their bytes with the reviewed pins. Reviewed
files in the project resource roots are also required in its archive. Resources
supplied by dependencies keep their existing byte checks without requiring copies. Projects
without the setting retain their existing resource checks.

Keep managed colors in the design package as `Aspect.COLOR` families with
`NumberValue` values in `Unit.ARGB`. Read those values from the admitted
package in the rendering layer. The ordinary check compares the compiled package
against the reviewed version, including palette values. For pixel regression,
have the scene runner call the production painter on a deterministic rendering
surface with fixed business inputs. For test-source runners, the Gradle adapter
passes both source roots and compiled test output locations. The checker rejects
missing or duplicate entry classes and runners outside that output.

## Frontend contract compatibility

From AtomLib 0.7.1, newly compiled protocol 2 contracts bind
`mechanism/atomlib` to the SHA-256 of the FCL03 interpreter epoch
`atomlib/fcl03/interpreter/1`. Keep the epoch stable across compatible changes,
including native packaging. A change that breaks interpretation of admitted
FCL03 contracts requires a new semantic epoch and an explicit decision on
which older bindings the interpreter can still support.

The epoch 1 interpreter also accepts the exact published 0.6.0 and 0.7.0
fingerprints as legacy bindings. The checker reproduces one of these legacy
bindings during ordinary validation of the same reviewed namespace and design
version. The candidate still has to match all reviewed bytes. A fresh
`compile-project` uses the semantic epoch. `MechanismIdentity.current()`
continues to report the full fingerprint from
`META-INF/atomlib/fcl/mechanism.sha256`.

`ContractRegistry.load` checks the canonical design, its matching manifest and
the host's supported profiles. Callers can catch
`com.atom.lib.frontend.contract.ContractCompatibilityException`, a subtype of
`IllegalArgumentException`, and inspect `reason()` for
`UNSUPPORTED_PROFILE`, `MECHANISM_MISMATCH`, `MISSING_MECHANISM_BINDING` or
`INVALID_MECHANISM_METADATA`. Hosts still check their own expected namespace
and design version. Page and recipe handles retain registry ownership.

### 0.7.2 compatibility rules / 兼容规则

0.7.2 保持 `atomlib/fcl03/interpreter/1`。修改已准入契约的解析、单位、绑定解释、布局/输入或声音语义，且旧输入会产生不兼容结果时，必须升 epoch 并明确旧绑定的支持范围；兼容 API 添加、资源所有权修复、原生库包装与发行路径变化不升代。完整构建指纹不能替代语义绑定，审定 manifest 的逐字节一致检查继续保留。

0.7.2 retains `atomlib/fcl03/interpreter/1`. Advance the epoch when admitted contracts would be interpreted incompatibly, including parsing, units, binding interpretation, layout/input or sound semantics. Document which older bindings remain supported. Compatible API additions, ownership fixes, native packaging and distribution changes do not advance it. The full build fingerprint is provenance, and the approved manifest must still match byte for byte.

`ResourceScope.accept` 拒绝已经持有的同一对象时抛出 `IllegalArgumentException`，包括过期票据；拒绝重复提交不释放原对象。过期或关闭后转交一个未持有的新对象，仍会释放该对象并返回 false。`ImageStore.acceptDecoded` 沿用这一所有权规则。

`ResourceScope.accept` throws `IllegalArgumentException` for an already owned object, including a stale-ticket duplicate, without closing the retained resource. A distinct new object transferred with a stale ticket or after closure is still disposed and returns false. `ImageStore.acceptDecoded` follows the same ownership rule.
