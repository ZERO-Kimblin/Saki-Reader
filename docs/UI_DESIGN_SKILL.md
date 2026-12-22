# Saki Reader UI 设计 Skill（Liquid Glass 3.1）

> 来源：B 站《8 分钟带你了解移动应用 UI 的一切》的七条基础原则 + Saki Reader 现有材质/组件体系。
> 本文既是设计规范，也是实现对照表：新增或修改 UI 时按此执行。

## 一、七条底层原则（视频总结）

| # | 原则 | 在 Saki Reader 里的落地 |
|---|------|--------------------------|
| 1 | **导航（Navigation）**：位置固定、层级浅、拇指可达、当前项一眼可辨 | 底部悬浮玻璃胶囊 Dock（5 Tab）+ 选中态主题色胶囊；平板自动切侧边 Rail；二级页面统一走 `paperComposable` 路由 + 返回键 |
| 2 | **尺度（Scale）**：字号/间距/圆角成体系，不随手写魔法数 | 字体 `AppFonts.SansSerif/Serif`；标题 28sp（折叠 21sp）、正文 14–15sp、辅助 11–12sp；间距 4/8/12/16/20；圆角由 `LocalCardTweaks.cornerRadiusDp` 统一缩放 |
| 3 | **内容优先（Content）**：先给内容，装饰退后 | 页头默认扁平、滚动折叠；玻璃只做浮层/卡片/底栏，不做满屏重装饰；封面是视觉主体 |
| 4 | **一页一任务（One page, one task）**：每屏只有一个主操作 | 书架=管理藏书；发现=浏览/筛选；书库=搜索与下载；统计=阅读数据；设置=偏好。发现页把书源/分类/排序/状态收进「更多」二级目录，主区域只留结果 |
| 5 | **手势（Gestures）**：直接操作 + 可见反馈 | 下拉刷新、左右滑切分区/维度、长按作品菜单、卡片按压回弹（`LocalCardTweaks.pressStrength`） |
| 6 | **动效（Motion）**：有目的、短促、可关闭 | 统一 `WenkuMotion` 时长/弹簧；折叠、展开、重排（`WenkuReflowScope`）都用 120–260ms；`LocalReduceMotion` 全局降级 |
| 7 | **空状态（Empty state）**：解释原因 + 给出下一步按钮 | `DiscoverEmptyState`：吉祥物 + 原因 + 主操作（重试/清除筛选/换源/管理书源）；搜索无结果同样给下一步 |

## 二、Liquid Glass 材质规范（Saki 3.1）

玻璃 = **采样源 + 高斯模糊 + 提饱和 + 半透明着色 + 单向暖白描边 + 柔和投影**，缺一不可。

1. **采样源**：`MainActivity` 在画质档允许实时玻璃（HIGH/MAX，API 31+）时始终把背景层（极光渐变/自定义壁纸）挂上 `layerBackdrop`，并 `LocalGlassBackdrop provides bgBackdrop`。
   - 底部 Dock 额外用 `rememberHomeDockBackdrop` 录制「Dock 背后的 Tab 内容条带」，做真正的内容模糊。
   - 阅读器路由（`LocalWenkuMainSurface = false`）不采样主界面背景。
2. **统一入口**：`com.example.ui.wenku.rememberCrystalSurface(...)`
   - 有采样源 → `Modifier.drawBackdrop(backdrop, shape, effects = { colorControls + vibrancy + wenkuGlassBlur(blur) + [lens] }, onDrawSurface = { drawRect(glassTint) })`
   - 无采样源/低版本/低画质/高对比度 → 实色渐变降级（不是透明消失）
   - `glassTint` 的 alpha 钳制在 **0.34–0.68**：保证至少 30% 的背景透过模糊层可见，杜绝「不透明白板」
3. **圆角**：`PaperCrystal.Pill`（胶囊）/ `Panel`（20dp）/ `Floating`（26dp）；卡片圆角由外观滑条按 `cornerRadiusDp/16` 等比缩放
4. **描边**：1dp 垂直渐变，顶部暖白高光 → 底部主题描边；暗色模式高光 alpha ≈ 0.16
5. **投影**：`shadow` 带主题色环境光（alpha 0.14–0.34），不用纯黑
6. **禁止**：在玻璃表面里再画不透明底色（会把模糊层盖死）；用 `alpha ≥ 0.9` 的渐变冒充玻璃

### 关键组件对照

| 组件 | 文件 | 材质 |
|------|------|------|
| 底部导航栏 / 侧边 Rail | `ui/components/AppBottomTabBar.kt` | 真玻璃 `drawBackdrop` + 0.56 alpha 着色 + 暖白描边；降级为 0.82 半透明 |
| 搜索栏（书架 / 书库） | `ui/wenku/WenkuGlass.kt` `WenkuSearchField`、`library/LibrarySearchControls.kt` `UnifiedSearchField` | 经 `WenkuGlassSurface`/`GlassCard` → `rememberCrystalSurface` 真玻璃 |
| 发现卡片 | `discover/DiscoverCards.kt` | 接入 `LocalCardTweaks`（圆角/着色/透明度/模糊半径） |
| 发现筛选「更多」面板 | `discover/DiscoverFilters.kt` | `GlassCard` + `WenkuTextButton(glassBlur=...)` 真玻璃 |
| 极光底 | `MainActivity.kt` `sakiAuroraBackground` | 主题底色 + 三团低饱和柔光，静态绘制、录进采样源 |

## 三、配色与层级

- 主色 `MaterialTheme.colorScheme.primary` 用于选中态、主按钮、进度；次色/第三色只进极光底和渐变，不抢内容
- 文本三级：`onSurface`（主）/ `onSurfaceVariant`（辅）/ `alpha .75`（弱）
- 浮层（Dock/搜索/菜单/弹窗）永远比内容高一级：更亮的描边 + 更大的投影 + 模糊
- 暗色模式：玻璃 tint 用 `#1B1830` 系而非纯黑，避免糊成一片

## 四、检查清单（改 UI 前过一遍）

- [ ] 这个玻璃表面有采样源吗？没有的话是不是明确走了降级？
- [ ] tint alpha 是否在 0.34–0.68？会不会又变成白板？
- [ ] 卡片参数（模糊/圆角/着色/透明度/按压）是否通过 `LocalCardTweaks` 读取？
- [ ] 新页面是否只有一个主操作？空状态有没有下一步按钮？
- [ ] 动效是否 ≤260ms、可被「减少动态效果」关闭？
- [ ] 触控目标是否 ≥48dp？文字对比度在高对比度模式下是否可读？
