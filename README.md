# Muse Helm

将手边的 Android 手机（兼顾日常主力机与闲置备机，支持 120Hz 高刷、AMOLED 屏幕与线性马达振感适配）改造成低延迟、横竖屏自适应的 **无线 Vibe Coding 控制台**，同时在 Windows 端附带同协议 **轻量 Web 伴生控制台** 与 **Chrome/Edge 多标签媒体桥接扩展**。

---

## 核心特性（V1.3.0）

1. **双模式语音输入文字**：
   - 主模式：手机原生 `AudioRecord`（16kHz PCM 二进制低延迟推流，无视局域网 HTTP 限制），支持 **按住说话（PTT）** + **点击锁定长录**，PC 端内置插件化 ASR（**本地离线 SenseVoice-Small ONNX** 一键下载至 `D:\Develop\AI-Cache\muse-helm\` + **云端 OpenAI/SiliconFlow/Groq 兼容 API**），配本地 **Vibe Coding 编程热词表** 与预留云端 LLM 口语纠偏开关。
   - 兜底模式：手机输入法实时直输 + 草稿确认弹窗 + 上屏自动回车开关。
   - 文本注入优先 Win32 `SendInput(KEYEVENTF_UNICODE)`，完全不碰剪贴板，避免污染 `SyncClipboard`。
2. **电脑端文字光标控制 & 临时鼠标**：
   - 精密点阵触控滑板（单指滑动逐字/逐行移光标、快滑按词跳转、联动线性马达 `PRIMITIVE_TICK` 刻度振感），带 `Shift` 选区锁、退格/删词/Home/End/回车/撤销/全选，并可一键切换 **临时鼠标模式**。
3. **自定义按键与多场景自动切换**：
   - Windows 端 Liquid Glass 可视化配置（打开/唤醒置顶软件、快捷键录制、多步宏、Prompt 短语、本地命令、实体卡片拖拽排序），修改实时推送手机。
   - 开箱预置「Vibe Coding」「影音刷视频」「常用桌面」三套场景，支持手机手动切与跟随电脑前台窗口自动切。
4. **系统主音量 + WASAPI 分应用独立混音**：
   - 独立调节或静音任意出声应用（Edge、抖音桌面版、网易云、PotPlayer 等）。
5. **视频播放控制 & 抖音/多源媒体同播切换**：
   - Windows 原生 **SMTC + WASAPI + Chrome/Edge Manifest V3 伴生扩展** 三路融合去重。
   - 即使在同一浏览器内同时播放 **抖音网页版 + B 站 / YouTube**，仍可清晰列出每个媒体标签页并免抢焦点切换受控源、播停、切上一条/下一条视频与精准拖动进度条。
6. **移动端专属增强**：
   - **M3 Expressive 柔彩** 横/竖屏双套自适应原生 Jetpack Compose UI（120Hz 物理弹簧动效 + 实时声波 Canvas + 浅/深双主题）。
   - **AMOLED 极暗防烧屏待机**（仅超时或手动进入时切纯黑微移时钟，正常亮屏清爽通透）。
   - **本地通知回传 Webhook（`POST /api/notify`）**：构建完成或 AI Agent 跑完后自动亮屏+震动唤醒手机提醒。
   - **无线 + USB 极速互备**：局域网 Wi-Fi（mDNS + UDP 自动发现 + 离线扫码配对 + Token 鉴权）+ Tailscale + 一键 `adb reverse` 有线极速通道。
   - **远程前台窗口切换**：手机已连接时单击顶部进程名即可拉取并置顶 PC 端任意桌面窗口（按具体窗口区分多开实例并即时刷新场景/状态），长按顶部胶囊打开连接/配对面板。
   - **Android 局域网无线一键升级（LAN OTA）**：PC 端自动识别同目录 `Muse_Helm-android.apk` + `android-update.json` 并通过已配对通道流式直推，手机端四重校验（大小/SHA-256/包名版本/签名指纹）后一键覆盖安装，支持取消下载与导出到下载目录手动安装兜底。

---

## 仓库结构

```text
Muse_Helm/
├── protocol/            # 协议规范 (PROTOCOL.md) 与共享类型 (types.ts)
├── windows/             # Windows 中枢 (Tauri v2 + Rust + React 19 + Liquid Glass)
├── web-lite/            # 附带轻量 Web 伴生控制台（内嵌进 PC 服务端 GET /）
├── browser-extension/   # Chrome / Edge MV3 多标签媒体桥接扩展
├── android/             # Android 主力 App (Kotlin 2.2.10 + Jetpack Compose, 零 GMS)
└── docs/                # 使用、部署与二次扩展指南
```

详见 [docs/使用与扩展指南.md](docs/使用与扩展指南.md)。
