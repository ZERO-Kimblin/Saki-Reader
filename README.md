<div align="center">

<img src="./app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" width="96" alt="Saki Reader 图标">

# Saki Reader

Android 小说、漫画与电子书阅读器。在线找书，离线续读，也能整理自己的藏书。

**[下载 APK](https://github.com/ZERO-Kimblin/Saki-Reader/releases/latest)** · [English](README_EN.md)

Android 7.0+ · ARM64 · 最新版本 v1.4.21

</div>

> ⚠️ **更新暂停公告**
>
> 本项目自 v1.4.21 起暂时停止功能更新。当前版本已包含预加载、发现页可读性过滤、返回落点记忆、首页设为书架等功能。代码仓库与 GitHub Releases 仍会保留；如有紧急问题，欢迎通过 [GitHub Issues](https://github.com/ZERO-Kimblin/Saki-Reader/issues) 提交，后续视情况处理。

## Saki Reader 特性

- **云端账号收藏夹双向同步**：登录禁漫天堂 / 拷贝漫画 / 再漫画 / NoyAcg 账号后，在「书架 → 云端收藏夹」查看并同步账号里的全部收藏（包含默认收藏夹与自定义收藏夹，自动翻页拉取完整列表并显示封面）；作品详情页在标签栏下方提供「加入本地书架」「收藏云端」两个快捷按钮。
- **预加载与可读性检测**：刷新发现页时自动过滤无法列出章节列表的作品，并预取前几章正文，提升阅读流畅度。
- **返回落点记忆与首页设为书架**：从任意页面返回时回到进入前的标签页，默认首页为书架，减少操作层级。
- **关键词 / 标签 / 作者屏蔽**：支持在发现与搜索中屏蔽指定关键词、标签或作者，减少不感兴趣的内容。
- **新增漫画源**：内置再漫画（zaimanhua）与 NoyAcg 书源。
- **看板娘图源**：设置页「看板娘图源」提供一键切换紫发魔女看板娘按钮，也可选择 waifu.pics / nekos.best 开源随机图源。
- **更轻快的阅读体验**：书架与收藏页布局间距优化、封面加载质量调优、阅读 UI 扁平化。
- **全新品牌外观**：独立包名 `com.saki.reader`，全新应用图标与开屏 Logo。

## 核心功能

- **找书与书架**：小说、漫画和聚合搜索；书架支持分类、检索、排序、列表与 3D 展示；支持在线收藏与续读。
- **下载与离线**：按来源下载整本小说或选择漫画章节，下载中心支持暂停、恢复与重试，下载内容可在书架按作品归并离线阅读。
- **小说与电子书**：支持 EPUB / TXT 导入，听书（TTS）、查词、批注、阅读统计与每日目标。
- **漫画阅读**：单页 / 双页 / 条漫 / 右到左等翻页模式，画质增强与翻译能力，章节缓存与下载。
- **书源管理**：在「设置 → 书源管理」启用、关闭或验证来源；支持导入 Venera 兼容 `.js` 漫画源与 Legado JSON 小说源，也支持从书源仓库同步。
- **备份与设备互传**：按类别导出 `.saki` 备份，支持合并或整机迁移，以及同 Wi-Fi / 热点设备间加密互传。
- **阅读进度**：自动记录阅读位置与已读章节，支持统计图表与阅读记录回顾。

## 内置书源

### 小说与电子书

爱丽丝书屋、番茄小说（公开聚合）、Novelia、Wenku8 Library、爱下电子书、全本小说网、话本小说、SF轻小说、书阁、拷贝漫画·轻小说、速读谷、笔趣阁、顶点小说、御宅书屋、Pixiv 等。

### 漫画

禁漫天堂（JM）、拷贝漫画、Pixiv、MangaDex 漫画、19漫画、嬉皮漫画、嗶哩漫畫、爱漫画、扑飞漫画、vomic漫画、再漫画、NoyAcg 等。

> 在线作品由第三方站点提供，搜索、在线阅读、可下载章节、账号要求与地区可用性以各来源当前状态为准。

## 更新记录

- **v1.4.21**：新增预加载与发现页可读性过滤；优化返回逻辑，从哪页进入返回后即回到哪页；默认首页设为书架。
- **v1.4.20**：修复番茄小说、爱下电子书等书源无法读取内容；新增源可读性检测；支持关键词 / 标签 / 作者屏蔽。
- **v1.4.19**：修复搜索页状态栏遮挡、搜索模式切换保留关键词、Yiove 书源内容显示；阅读 UI 扁平化。
- **v1.4.18**：修复拷贝漫画反盗版拦截与登录、Breeze 源单项下载/删除、再漫画与 NoyAcg 云同步。
- **v1.4.15**：修复 3D 书架只显示本地书、首启引导、快速切页闪退。

## 安装与上手

1. 在 [GitHub Releases](https://github.com/ZERO-Kimblin/Saki-Reader/releases/latest) 下载 ARM64 APK，按系统提示安装。
2. 打开「书架 → 导入新书」选择本地文件，或从「书库」选择小说、漫画或聚合搜索。可到「设置 → 书源管理」启用需要的来源。
3. 在「书架」顶部切换「本地收藏 / 云端收藏夹」，登录禁漫天堂、拷贝漫画、再漫画或 NoyAcg 账号后点刷新即可同步账号收藏。
4. 在「发现 → 屏蔽管理」可设置关键词、标签或作者屏蔽；在「设置 → 看板娘图源」可一键切换紫发魔女看板娘或选择其他图源。

## 开发

使用 Kotlin、Jetpack Compose、Material 3、Room、OkHttp、Coil 与 WorkManager。

环境要求：JDK 17+、Android SDK 35、Build Tools 36.1.0、NDK 29.0.14206865、CMake 3.22.1。

```bash
./gradlew :app:assembleDebug
```

正式版构建请配置 `release-signing.properties`（`storeFile`、`storePassword`、`keyAlias`、`keyPassword`）后执行：

```bash
./gradlew :app:assembleRelease
```

### 目录结构

- `app/src/main/java/com/example/`：应用源码（`cloudsync/` 云端收藏同步、`ui/` 界面、`source/` 书源框架、`data/` 数据层、`transfer/` 备份互传等）
- `app/src/main/assets/`：内置 JS 书源、字体与规则资源
- `app/src/main/res/`：图标、主题与字符串资源
- `app/schemas/`：Room 数据库 schema（当前版本 21）

## 反馈与许可

欢迎通过 [GitHub Issues](https://github.com/ZERO-Kimblin/Saki-Reader/issues) 反馈问题或提出建议。

原创源代码采用 [MIT 许可](LICENSE)。第三方内容和组件依各自许可使用，漫画云收藏协议参考了 Breeze 开源插件设计，Pixiv 书源登录与发现流程参考了 [pixez-flutter](https://github.com/Notsfsssf/pixez-flutter)，阅读界面交互参考了 [Wenku8 Flutter](https://github.com/mikufoxxx/Wenku8_Flutter)，感谢原作者与贡献者。
