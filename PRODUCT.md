# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

- **核心用户**：作者本人（重度日常自用），在 Windows 桌面进行 Vibe Coding / AI 辅助编程与多任务处理时，将手边的 Android 主力机或闲置备机作为桌面副屏控制台。
- **次级受众**：GitHub 开源社区中的中文开发者与高效率桌面用户，需要直接上手而非阅读大量界面说明。

## Product Purpose

将 Android 手机变成低延迟、零心理负担的 Windows 桌面副屏控制台与跨设备协同中枢，把高频 AI 编程语音输入、光标/临时鼠标操控、自定义快捷键/宏、系统与分应用混音、多源媒体播控、隐私隔离剪贴板以及双向文件传输收敛到一屏直达的随手交互中。

成功标准：高频操作一步直达、盲操顺手且低打扰，日常插电桌放或主力机随手切入时长期稳连、零配置负担。

## Positioning

不依赖云端账号或第三方中转，通过本地直连链路（USB `adb reverse` > 局域网 Wi-Fi > Tailscale > 反向代理）把普通 Android 手机转化为深度接入 Windows 原生能力的模块化控制台：

- 文本注入直接走 Win32 `SendInput(KEYEVENTF_UNICODE)`，完全不污染系统剪贴板；
- 支持本地离线 SenseVoice ONNX 语音识别与云端兼容 API 双轨切换；
- Windows SMTC + WASAPI + Chrome/Edge MV3 扩展三路融合，可在同一浏览器多视频标签间免抢焦点独立控源；
- 剪贴板按「推给 / 接收」双向白名单严格隔离，文件传输默认低打扰、局域网小文件自动落盘且支持断点续传。

## Operating Context

- **硬件与形态**：Android 9+ 主力机或桌面支架备机（横屏/竖屏随时切换，高刷 AMOLED 屏幕与线性马达硬件），搭配 Windows 桌面 PC；另有 `web-lite/` 轻量伴生页与 Chrome/Edge MV3 媒体桥接扩展协同工作。
- **使用节律**：写代码或与 AI Agent 协作时单手/随手盲操（按住说话、切窗口、触发宏、拖动光标、调单个应用音量或暂停后台视频）；空闲或等待长任务时切入极暗防烧屏待机，构建或 Agent 完成后通过本地 Webhook 亮屏震动唤醒。
- **多机环境**：同一台手机可保存多台 PC 独立档案一键切换；一台 PC 也可连接多台手机，并为每台设备独立记忆页面布局与自定义备注名。

## Capabilities and Constraints

- **核心模块化体系**：11 类尺寸自适应组件（按键组面板、单个独立按键、语音舱、磁力触控板、独立光标编辑键条、媒体播控、主音量推子、应用混音台、快捷窗口列表、系统状态 HUD、页面跳转按钮），支持竖屏 `4×10` / 横屏 `12×6` 一屏网格、5 套预设大屏、进程驱动自动切页（含单页防切走）与双端布局同步。
- **跨设备能力**：双模式语音输入（16kHz PCM 原生推流 + 输入法直输兜底）、点阵光标触控板与临时鼠标、共享按键组与宏、WASAPI 分应用独立混音、多源媒体播控、双向隔离剪贴板（文本与图片、通知栏/快捷磁贴/系统分享触发）、双向文件传输（HTTP Range 断点续传）及双端应用内升级（GitHub Releases + 局域网协同）。
- **Android 平台约束**：Kotlin + Jetpack Compose 原生实现，零 GMS 依赖，`minSdk 28 / targetSdk 34`（保留 `targetSdk 34` 以兼容 MIUI/HyperOS 自更新安装），仅构建 `arm64-v8a`；需兼顾 120Hz 高刷手感、线性马达振感、AMOLED 极暗防烧屏待机与后台保活稳连。
- **隐私与本机部署约束**：无云端账号体系；离线 ASR 模型落盘 `D:\Develop\AI-Cache\muse-helm\`，不静默占 C 盘；Windows 端绿色单文件部署，配置动态落盘于 `<系统文档目录>\HengSwDoc\Muse_Helm\config.json`。
- **双端对齐约束**：本仓库同时包含 `android/`（本 `PRODUCT.md` 的主目标平台）与 `windows/`（Tauri v2 + React 桌面中枢）、`web-lite/`、`browser-extension/`，共享 `protocol/PROTOCOL.md` 与 `protocol/types.ts`；两端的组件类型、布局预览、设备备注名与核心概念术语必须严格对齐。
- **未决项**：若后续单独使用 Impeccable 面向 `windows/` 或 `web-lite/` 进行 Web 专项迭代，需届时明确子端范围或切换平台配置。

## Brand Commitments

- **产品名称**：`Muse Helm`（中文语境下保留英文名，不强行翻译）。
- **语言与表达**：简体中文为主、精准极简的工具语态；界面不靠说明文案、标语或教学弹窗支撑，靠布局与直接反馈传达意图。
- **既有标识资产**：应用图标已存在于 [ic_launcher.png](android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png) 及 Windows 端 `windows/src-tauri/icons/`。

## Evidence on Hand

- 产品概览与功能清单：[README.md](README.md)
- 部署、使用与扩展指南：[docs/使用与扩展指南.md](docs/使用与扩展指南.md)
- 跨端通信协议与共享类型：[protocol/PROTOCOL.md](protocol/PROTOCOL.md)、[protocol/types.ts](protocol/types.ts)
- Android 原生源码与图标：`android/app/src/main/java/com/musehelm/app/`、`android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.png`
- Windows 桌面端、轻量 Web 端与浏览器扩展：`windows/src/`、`web-lite/index.html`、`browser-extension/`
- **严禁编造的内容**：当前仓库没有外部用户评价、下载量统计、媒体报道或第三方基准跑分数据，后续文案与界面不得虚构此类背书。

## Product Principles

1. **极简低文字密度，高频一步直达**：删掉说明文字后仍须一眼看懂怎么操作；优先用布局、状态与直接操作替代解释性文案和多余弹窗。
2. **桌面副屏与随手盲操优先**：核心交互保持一屏直达与低层级嵌套，优先保证横竖屏自适应、触控精度、振感反馈与 AMOLED 长时间亮屏/待机安全。
3. **隐私与本机优先**：本地直连与离线能力作为默认路径，不引入强制云端账号，不越权读写剪贴板或静默传输文件。
4. **双端能力与命名一致**：Windows 布局工作台、协议定义与 Android 实际渲染保持单一事实来源，组件、页面与设备名称在双端无歧义对齐。
5. **稳连无感优于花哨配置**：链路优选、后台保活、防回环与升级校验默认可靠运转，把复杂度留在底层而非抛给用户。
