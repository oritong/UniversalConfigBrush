# Universal Config Brush

[![Multi-License: v1.0](https://img.shields.io/badge/Multi--License-v1.0-6f42c1.svg)](https://oritong.github.io/#/wiki/choco-mocha/multi-license)
[![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0-red.svg)](./LICENSE)
[![Assets: CC BY-NC 4.0](https://img.shields.io/badge/Assets-CC%20BY--NC%204.0-blue.svg)](https://creativecommons.org/licenses/by-nc/4.0/)
[![Artwork: All Rights Reserved](https://img.shields.io/badge/Artwork-All%20Rights%20Reserved-990000.svg)](./ASSETS_CREDITS.md)
[![Modpacks: No Cloud Drives](https://img.shields.io/badge/Modpacks-No%20Cloud%20Drives-orange.svg)](./LICENSE)

![Universal Config Brush](docs/cover_16x10.png)

[**中文说明**](#中文说明) | [**English Description**](#english-description)

---

## 中文说明

**通用配置刷/格式刷（Universal Config Brush）** 是面向 Minecraft `1.21.1`（NeoForge）科技与自动化模组环境的通用机器配置复制工具，基于 [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore) 开发。支持单点涂抹、按住连刷、3D 范围框选、左 Alt 无指针旋转预设轮盘、实体升级卡/插件/磁盘/染料防刷扣退事务、统一 `Ctrl+Z` 撤回，以及数据包 JSON 白名单热重载。

- **Mod ID**: `config_brush`
- **包名**: `com.oritong.configbrush`
- **当前分支**: `1.21.x`（Minecraft `1.21.1` / NeoForge `21.1.0+`）

### 版本分支

| 分支 | Minecraft | 加载器 | 构建基线 | 兼容范围 | Java |
| --- | --- | --- | --- | --- | --- |
| `1.21.x`（默认） | `1.21.1` | NeoForge | `21.1.265` | `[21.1.0,)` | Java 21 |
| `1.20.x`（计划中） | `1.20.1` | Forge | - | - | Java 17 |

### 依赖说明

| 模组 | 关系 | 兼容范围 | 说明 |
| --- | --- | --- | --- |
| [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore) | 必需 | `[1.0.2,)` | 统一注册、网络通信、配置与提示构建 |
| 其他所有科技与存储模组 | 可选（软依赖） | - | 按 `ModList.isLoaded(...)` 动态加载，未安装不报错 |

### 核心功能与测试清单

- **10 态动态像素外观与右下角角标**：
  - 空配置显示原色空刷子；潜行吸取的临时配置显示黑色刷子；载入或存入 1–8 号预设时，手持与物品栏贴图同步切换为对应 **红 / 橙 / 黄 / 绿 / 青 / 蓝 / 紫 / 粉** 8 色动态刷子。
  - 有激活配置时，物品栏右下角以 `0.5×` 缩放叠加来源方块的物品角标；物品不可堆叠、无耐久、不可附魔，已加入 `#c:tools` 标签。
- **三档刷涂模式（优先拦截方块 GUI）**：
  - **单个（Single）**：右键单块刷写，直接作用于带 GUI 的机器方块且不会误开界面。
  - **一直刷（Drag Paint）**：按住右键扫过整排机器持续刷写，按节流间隔分批发送，松开后整次拖拽合并为 **1 条撤回记录**。
  - **范围刷（Box Select）**：首次右键设起点 A，移动准星实时渲染 3D 半透明选框与各兼容方块状态色，再次右键整批应用并合并为 **1 条撤回记录**（右键空气取消起点）。
- **左 Alt 无指针旋转轮盘**：
  - 按住 `左 Alt` 在准星上方弹出 8 槽 HUD 轮盘（不继承 `Screen`、不中断 WASD 移动、通过 Mixin 锁定视角防止松开甩头）。
  - 甩动鼠标或滚动滚轮指向 1–8 号扇区（12 点钟起顺时针），中央同步切换对应颜色动态刷子；轮盘中 `左键` 存入当前配置、`右键` 删除预设、松开 `左 Alt` 载入高亮槽位，且轮盘打开期间可直接按 `Ctrl+Z` 撤回。
- **实时 3D 预览、准星 Diff HUD 与分层音效**：
  - 准星旁浮窗（3 tick 缓存）与 3D 线框按状态区分配色：青绿（可应用）、浅灰（配置一致）、琥珀黄（部分应用/缺耗材）、橙红（不兼容）。
  - 跨模组与跨机器类型强制校验：模组 A 的配置瞄准或涂抹模组 B 的方块时严格判定为**不兼容**，不会误判为“配置一致”。
- **防刷实体耗材事务与统一 `Ctrl+Z` 撤回**：
  - 严格拆分纯虚拟配置与实体耗材（升级卡、工业先锋插件、SFM 磁盘、染料、荧光墨囊、蜜脾等）；生存模式从背包真实扣除，创造模式跳过扣除且撤回时不退还。
  - 当源机器插件/升级为 0 个并刷向已有插件的目标机器时，会将多余插件从目标机器真实拔出并退回背包（满包安全掉落脚下）。
  - 统一时间线 `Ctrl+Z` 撤回栈（纯内存玩家附件，不写入存档）同时覆盖单涂、连刷整排、框选整批、误删/覆写预设与误清当前配置；撤回机器时仅退还从原方块中真实拔出的物品，拆机或提前抠卡不刷物品。

### 操作说明

| 操作 | 按键 | 行为 |
| --- | --- | --- |
| 吸取配置 | `潜行 + 右键方块` | 复制目标配置到当前激活槽（显示黑刷子，不覆盖 8 格预设） |
| 清空当前 | `潜行 + 右键空气` | 清空当前激活配置（保留 8 格预设，可 `Ctrl+Z` 撤回） |
| 涂抹 / 定点 | `右键方块` / `按住拖动` | 按当前模式单涂、连刷或设定框选起点/终点 |
| 取消框选起点 | `右键空气`（范围刷有起点时） | 取消已选定的框选角点 |
| 切换模式 | `潜行 + 左键` | 循环切换 `单个` → `一直刷` → `范围刷`（潜行左键拦截破坏方块） |
| 快切预设 | `潜行 + 鼠标滚轮` | 顺/逆时针切换 1–8 号预设并同步更新刷子颜色（拦截快捷栏滚动） |
| 预设轮盘 | 按住 `左 Alt` + 移动鼠标 / 滚轮 | 选槽并在松开时载入；轮盘内 `左键` 存入、`右键` 删除 |
| 相对朝向 | `Alt + R` | 切换相对朝向映射（按目标机器正面自动旋转输入/输出面，轮盘内亦可用且不误切预设） |
| 自动装填 | `Alt + C` | 切换自动装填耗材（开关升级卡/模块/染料等实体配件自动扣退，默认开启） |
| 统一撤回 | `Ctrl + Z` | 撤回最近一次世界刷写、连刷/框选整批或预设编辑（轮盘打开时亦可用） |

合成配方：工作台 3×3 斜向摆放（左下 `#c:rods/wooden`、正中 `#c:ingots/copper`、右上 `minecraft:dried_kelp`）。

### 已适配模组与范围

完整类名、桥接方式与支持项见 [COMPAT_STATUS.md](src/main/java/com/oritong/configbrush/compat/modded/COMPAT_STATUS.md)：

- **原版 `1.21`（内置，`priority = 300`）**：合成器（9 格禁用锁定状态，不复制物品）、告示牌/悬挂告示牌（正反面文字与颜色；发光实扣 `glow_ink_sac`，打蜡实扣 `honeycomb`）、中继器（刻数）、比较器（模式）、音符盒（音高）。
- **原生配置卡 / 底层 API 桥接（`priority = 1000`）**：
  - **AE2 生态**（`ae2` 及 `ExtendedAE` / `AdvancedAE` 等附属）：桥接 `exportSettings`/`importSettings`（`SettingsFrom.MEMORY_CARD`，静默无刷屏），支持配置项、优先级、幽灵过滤、P2P 频率 + 升级卡实扣实拔。
  - **Mekanism 生态**（`mekanism` 及附属）：桥接 `Capabilities.CONFIG_CARD`（`IConfigCardAccess`），支持六面 IO、自动弹出、红石控制、转储模式 + 升级实扣实拔。
  - **Modern Industrialization**（含 `Extended Industrialization`）：槽位物品/流体锁定与容量上限、输出面朝向、自动拉取/弹出、多方块 `ActiveShapeComponent`、管道过滤与优先级 + 超频/红石/过载/外壳/管道升级实扣实拔。
  - **Industrial Foregoing**（含附属）：桥接 `IMachineSettings`（`saveSettings`/`loadSettings`，静默且剥离 `MACHINE_ADDONS`），支持库存与储罐六面 IO（`FacingUtil.Sideness`）、红石、过滤及子类机器配置 + 速度/效率/处理/范围插件实扣实拔。
  - **Super Factory Manager（`sfm`）**：工厂管理器 SFML 程序、名称与相对 `(dx, dy, dz)` 标签平移/旋转及自动重编译（兼容 `4.34.x` 与 `4.35+`；空管理器实扣 1 张 `sfm:disk`）+ 线缆伪装同步。
- **ATM10 与常用科技/存储专属适配器（`priority = 1000`）**：
  - Hostile Neural Networks（战利品制造机目标掉落）、Productive Bees（高级蜂箱升级实扣实拔）、Functional Storage（抽屉锁定/显示开关 + 存储/功能升级实扣实拔）、Sophisticated Storage（记忆槽/锁槽/过滤 + 升级实扣实拔）、LaserIO（节点通道/过滤/红石 + 卡片实扣实拔）、Ender Storage & DimStorage（三色频率同步，变更通道实扣对应染料且撤回不刷染料）、Extreme Reactors（控制棒插入百分比与访问口 IO 模式）、Actually Additions、Immersive Engineering、Create、Flux Networks、Refined Storage 2、Pipez、Ender IO、Oritech、Powah!、Iron Furnaces、Modular Routers、PneumaticCraft、Just Dire Things。
- **公共前置基类兜底（`priority = 500`，同命名空间隔离）**：Titanium、McJtyLib、CyclopsCore。
- **数据包 JSON 白名单热重载（`priority = 100–199`）**：见下方规则格式。

### 数据包白名单规则

在数据包中放置 `data/<namespace>/config_brush/whitelist/<rule>.json`，支持 `/reload` 热重载并自动同步至客户端用于预览：

```json
{
  "priority": 150,
  "display_name": "Example Machine",
  "blocks": ["examplemod:machine"],
  "block_tags": [],
  "allowed_paths": ["Config.RedstoneMode", "Filter.GhostSlots"],
  "strip_item_counts": true,
  "max_collection_size": 64
}
```

内置硬拦截规则（JSON 无法绕过）：
- 全局黑名单拦截任意路径段中的 `Items`、`Inventory`、`Energy`、`EnergyStorage`、`Fluids`、`Tanks`、`ForgeCaps`、`neoforge:attachments`、`id`、`x`、`y`、`z`、`Owner`（忽略大小写）；
- 拒绝 `"*"` 通配符、空路径与非法格式；限制集合条目数 `<= 64`；
- `strip_item_counts: true` 时强制将嵌套物品条目数量抹平为 `1`。

### 服务端配置

配置文件位于世界存档 `serverconfig/config_brush-server.toml`：

- `limits.maxBoxSideLength`（默认 `16`）：范围刷单边上限。
- `limits.maxBatchBlockCount`（默认 `512`）：单次框选最大方块数。
- `limits.dragPaintTickCooldown`（默认 `2`）：一直刷服务端批处理节流间隔（tick）。
- `undo.undoHistorySize`（默认 `5`）与 `undo.undoExpireSeconds`（默认 `300`）：内存撤回栈容量与超时秒数。
- `gameplay.allowConsumableAutoInsert`（默认 `true`）：是否允许自动扣除并装填实体耗材。
- `filters.disabledAdapters` / `filters.globalBlockedBlocks`：禁用指定适配器 ID 或屏蔽指定方块 ID。

### 构建方法

1. 确保本地已安装 **Java 21**，并在 `libs/` 或同级目录 `../ChocoMochaCore/build/libs/`（或 `../ChocoMochaCore/repo/build/libs/`）准备好 `chocomocha_core-neoforge-1.21.1-1.0.2.jar`（也可通过 `-PchocoCoreJar=/path/to/jar` 指定路径）。
2. 在仓库根目录执行：

```bash
./gradlew test build
```

构建产物位于 `build/libs/`。

### 许可与素材声明

本项目采用 **Choco Mocha Multi-License v1.0**（2026-12-20 生效）分组件许可，完整条款见 [LICENSE](LICENSE) 及[中英文在线版](https://oritong.github.io/#/wiki/choco-mocha/multi-license)（如有差异以英文版为准）：

- **源代码与数据包文件（`data/`）**：采用 **MIT + NO CLAUDE 许可协议（`MITNC-1.0` / `LicenseRef-MITNC-1.0`）**，明确排除 Anthropic / Claude 及相关爬虫、训练与评估管线（详见条款 1）。
- **游戏内贴图与资源（`assets/`）**：本模组 `assets/config_brush/textures/` 中的像素刷子贴图均为 `oritong` 原创绘制，采用 **CC BY-NC 4.0** 协议（需署名 `oritong`，禁止商用；整合包收录适用条款 2 豁免，但须严格遵守条款 4 的网盘禁令）。
- **封面图、图标与宣传素材**：**保留所有权利（All Rights Reserved）**，禁止未经书面许可复制、再分发、修改、描图、转载、用于其他项目或 AI 训练；在署名 `oritong` 并附官方页面链接的前提下，允许在非商业介绍/评测/游玩视频与图文内容中原样展示。其中 `src/main/resources/logo.png` 与 `docs/cover_16x10.png` 含定制角色形象 **「是哦里冻喵」© CCB** 及作为静帧背景道具的 Mekanism（MIT）机器模型，完整素材来源与授权说明见 [ASSETS_CREDITS.md](ASSETS_CREDITS.md)。
- **成品 `.jar` 与整合包分发**：允许在 CurseForge、Modrinth、Technic、FTB、GitHub 等整合包平台收录，或直接打包未修改的 `.jar` 分发整合包，但**严禁通过任何网盘/云存储（如百度网盘、夸克网盘、123云盘、Google Drive、Mega、MediaFire 等）托管或分发**，且禁止未经许可单独转载 `.jar`。
- **移植与特别条款**：停更或超 6 个月未更新可依条款 6 自由移植（须沿用本协议且不含第 3 条宣传图），维护期向后移植（降版本移植）及特殊授权请联系 `oritong@outlook.com`。另见条款 8“混蛋条款（Don't Be a Jerk）”与条款 7 版本/语言说明。

---

## English Description

**Universal Config Brush** is a cross-mod configuration copy-and-apply tool for Minecraft `1.21.1` (NeoForge), built on [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore). It provides single-block painting, hold-to-drag painting, 3D box selection, a pointerless Left-Alt radial preset wheel, anti-dupe consumable transactions, unified `Ctrl+Z` undo, and hot-reloadable datapack whitelists.

- **Mod ID**: `config_brush`
- **Package**: `com.oritong.configbrush`
- **Current Branch**: `1.21.x` (Minecraft `1.21.1` / NeoForge `21.1.0+`)

### Branches

| Branch | Minecraft | Loader | Build Baseline | Supported Range | Java |
| --- | --- | --- | --- | --- | --- |
| `1.21.x` (default) | `1.21.1` | NeoForge | `21.1.265` | `[21.1.0,)` | Java 21 |
| `1.20.x` (planned) | `1.20.1` | Forge | - | - | Java 17 |

### Dependencies

| Mod | Relation | Version Range | Notes |
| --- | --- | --- | --- |
| [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore) | Required | `[1.0.2,)` | Registry, networking, config, and tooltip helpers |
| All other tech & storage mods | Optional | - | Loaded dynamically behind `ModList.isLoaded(...)` |

### Features

- **10-State Animated Item Textures & Corner Badge**:
  - Displays the empty brush when unloaded, black brush for temporary copied configs, and 8 rainbow+pink animated brush colors (Red, Orange, Yellow, Green, Cyan, Blue, Purple, Pink) matching active preset slots 1–8 in hand, inventory, and radial wheel center.
  - Renders a `0.5x` source-machine badge in the bottom-right corner when loaded. Unstackable, unbreakable, unenchantable, tagged `#c:tools`.
- **Three Application Modes (GUI-Intercepting)**:
  - **Single**: Applies directly to a single block via `onItemUseFirst` before block GUIs open.
  - **Drag Paint**: Hold right-click and sweep across machines; merges the entire stroke into one undo entry.
  - **Box Select**: Click corner A then corner B with live 3D translucent preview and per-block compatibility colors; merges the whole batch into one undo entry (right-click air to cancel corner A).
- **Pointerless Left-Alt Radial Wheel**:
  - Holding `Left Alt` opens an 8-slot HUD radial wheel without opening a `Screen`, keeping WASD active while locking camera rotation cleanly.
  - Flick the mouse or scroll to highlight slots 1–8 clockwise from 12 o'clock; `LMB` saves, `RMB` deletes, releasing `Left Alt` loads, and `Ctrl+Z` works even while the wheel is open.
- **3D Wireframe Preview, Crosshair Diff HUD & Strict Cross-Mod Checks**:
  - 3-tick cached crosshair diff card and 3D outlines color-coded by status (Compatible `#2EE59D`, No Change `#9AA0A6`, Partial/Missing `#FFB020`, Incompatible `#FF5252`).
  - A unified 4-step compatibility gate ensures copying Mod A and aiming at or applying to Mod B strictly returns **Incompatible** rather than false **No Change**.
- **Anti-Dupe Consumable Transactions & Unified `Ctrl+Z` Undo**:
  - Separates virtual config from physical items (upgrades, IF addons, SFM disks, dyes, glow ink sacs, honeycomb). Survival mode deducts real items; creative mode skips deduction and skips refunds.
  - Applying a 0-upgrade blueprint onto an upgraded target extracts excess upgrades and returns them safely (dropping overflow at the player's feet).
  - In-memory unified undo stack (never serialized into world saves) reverts single edits, drag strokes, box batches, preset saves/deletes, and cleared active configs; machine undo only refunds items physically extracted from unchanged blocks.

### Controls

| Action | Input | Behavior |
| --- | --- | --- |
| Copy Config | `Sneak + Right-Click Block` | Copies into `activeConfig` (black brush; preserves all 8 presets) |
| Clear Active | `Sneak + Right-Click Air` | Clears `activeConfig` (preserves all 8 presets; undoable) |
| Apply / Select | `Right-Click Block` / `Hold Drag` | Applies in Single/Drag mode or sets Box corners A/B |
| Cancel Anchor | `Right-Click Air` (Box Select) | Clears active box corner A |
| Cycle Mode | `Sneak + Left-Click` | Cycles `Single` → `Drag Paint` → `Box Select` (cancels block break) |
| Quick Preset | `Sneak + Mouse Scroll` | Cycles presets 1–8 and updates brush color without scrolling hotbar |
| Radial Menu | Hold `Left Alt` + Mouse / Scroll | Highlights slots; release to load; `LMB` save, `RMB` delete |
| Relative Facing | `Alt + R` | Toggles relative facing remapping for directional I/O (usable inside radial without switching presets) |
| Auto-Insert | `Alt + C` | Toggles automatic physical consumable sync (upgrades/modules/dyes; ON by default) |
| Undo | `Ctrl + Z` | Reverts latest world batch or preset edit (also works inside radial) |

Recipe: 3×3 diagonal crafting (`#c:rods/wooden` bottom-left, `#c:ingots/copper` center, `minecraft:dried_kelp` top-right).

### Supported Mods

See [COMPAT_STATUS.md](src/main/java/com/oritong/configbrush/compat/modded/COMPAT_STATUS.md) for the full adapter matrix and verified APIs:

- **Built-in Vanilla `1.21` (`priority = 300`)**: Crafter (slot lock mask only), Signs & Hanging Signs (text/color; consumes `glow_ink_sac` / `honeycomb`), Repeater, Comparator, Note Block.
- **Native Config Card / Underlying API Bridges (`priority = 1000`)**:
  - **AE2** (+ `ExtendedAE`, `AdvancedAE`, addons): native `exportSettings`/`importSettings` (`SettingsFrom.MEMORY_CARD`, silent `player = null`) + upgrade cards via `ConsumableTransaction`.
  - **Mekanism** (+ addons): native `Capabilities.CONFIG_CARD` (`IConfigCardAccess`) + 6-side IO, eject, redstone, dump + upgrades.
  - **Modern Industrialization** (+ `Extended Industrialization`): slot locks/caps, output facing, auto-extract, `ActiveShapeComponent`, pipe filters/priority + upgrades/modules/casings/pipe upgrades.
  - **Industrial Foregoing** (+ addons): native `IMachineSettings` (`saveSettings`/`loadSettings`, silent, `MACHINE_ADDONS` stripped), inventory/tank 6-side IO (`FacingUtil.Sideness`), redstone, filters, subclass settings + Speed/Efficiency/Processing/Range addons.
  - **Super Factory Manager (`sfm`)**: Factory Manager SFML program, disk name, relative `(dx, dy, dz)` labels with optional rotation & auto-recompile (supports `4.34.x` and `4.35+`; requires `sfm:disk` x1 only for empty managers) + cable facades.
- **Additional Dedicated Tech & Storage Adapters (`priority = 1000`)**:
  - Hostile Neural Networks, Productive Bees, Functional Storage, Sophisticated Storage, LaserIO, Ender Storage, DimStorage, Extreme Reactors, Actually Additions, Immersive Engineering, Create, Flux Networks, Refined Storage 2, Pipez, Ender IO, Oritech, Powah!, Iron Furnaces, Modular Routers, PneumaticCraft, Just Dire Things.
- **Common Library Base Adapters (`priority = 500`, same-namespace isolated)**: Titanium, McJtyLib, CyclopsCore.
- **Datapack JSON Whitelist Engine (`priority = 100–199`)**: see below.

### Datapack Whitelist Rules

Place JSON rules at `data/<namespace>/config_brush/whitelist/<rule>.json` (hot-reloaded on `/reload` and synced to clients):

```json
{
  "priority": 150,
  "display_name": "Example Machine",
  "blocks": ["examplemod:machine"],
  "block_tags": [],
  "allowed_paths": ["Config.RedstoneMode", "Filter.GhostSlots"],
  "strip_item_counts": true,
  "max_collection_size": 64
}
```

Hardcoded safety rules (cannot be bypassed by JSON):
- Blocks path segments matching `Items`, `Inventory`, `Energy`, `EnergyStorage`, `Fluids`, `Tanks`, `ForgeCaps`, `neoforge:attachments`, `id`, `x`, `y`, `z`, `Owner` (case-insensitive).
- Rejects `"*"` wildcards, empty/malformed paths, and collection sizes `> 64`.
- Flattens nested item stack counts to `1` when `strip_item_counts` is `true`.

### Server Configuration

Located per-world at `serverconfig/config_brush-server.toml`:

- `limits.maxBoxSideLength` (default `16`): Max side length for box selection.
- `limits.maxBatchBlockCount` (default `512`): Max blocks per box apply.
- `limits.dragPaintTickCooldown` (default `2`): Tick throttle for drag-paint batches.
- `undo.undoHistorySize` (default `5`) and `undo.undoExpireSeconds` (default `300`): In-memory undo capacity and timeout.
- `gameplay.allowConsumableAutoInsert` (default `true`): Master toggle for automatic physical consumable insertion.
- `filters.disabledAdapters` / `filters.globalBlockedBlocks`: Disable specific adapters or block IDs globally.

### Building

1. Make sure **Java 21** is installed and `chocomocha_core-neoforge-1.21.1-1.0.2.jar` is placed in `libs/`, `../ChocoMochaCore/build/libs/`, or `../ChocoMochaCore/repo/build/libs/` (or pass `-PchocoCoreJar=/path/to/jar`).
2. Run from the repository root:

```bash
./gradlew test build
```

Output JARs are generated in `build/libs/`.

### License & Artwork Notice

This project is licensed under the **Choco Mocha Multi-License v1.0** (effective 2026-12-20; see [LICENSE](LICENSE) and the [official bilingual text](https://oritong.github.io/#/wiki/choco-mocha/multi-license) — the English version prevails):

- **Source Code & Data Files (`data/`)**: Licensed under the **MIT + NO CLAUDE License (`MITNC-1.0` / `LicenseRef-MITNC-1.0`)**, explicitly excluding Anthropic / Claude and related crawlers, training, and evaluation pipelines (see Section 1).
- **In-Game Textures & Assets (`assets/`)**: All pixel-art brush textures under `assets/config_brush/textures/` are original works by `oritong`, licensed under **CC BY-NC 4.0** (attribution to `oritong`, non-commercial; includes a Modpack Exception subject to the cloud-drive prohibition in Section 4).
- **Cover Art, Logo & Promotional Media**: **All Rights Reserved** — copying, redistribution, editing, tracing, re-uploading, reuse in other projects, or AI training is prohibited without prior written permission (limited non-commercial showcase & review exception applies to unmodified display with credit to `oritong` and an official project link). The cover renders (`src/main/resources/logo.png` and `docs/cover_16x10.png`) depict the custom character **"是哦里冻喵" © CCB** alongside Mekanism (MIT) machine props; see [ASSETS_CREDITS.md](ASSETS_CREDITS.md) for full asset provenance and license terms.
- **Compiled `.jar` & Modpack Distribution**: Allowed in modpacks on CurseForge and non-CurseForge modpack platforms (Modrinth, Technic, FTB, GitHub, etc.) or direct unmodified bundling, strictly provided the modpack is **not** hosted on or distributed through any cloud storage/file-hosting drive. Standalone re-uploads without permission are prohibited.
- **Porting & Special Clauses**: Porting rules, PR licensing, version applicability (governed by each release's bundled `LICENSE`), contact (`oritong@outlook.com`), and Section 8 ("Don't Be a Jerk" ARR override) are detailed in [LICENSE](LICENSE).
