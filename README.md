# Universal Config Brush

[![Multi-License: v1.0](https://img.shields.io/badge/Multi--License-v1.0-6f42c1.svg)](https://oritong.github.io/#/wiki/choco-mocha/multi-license)
[![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0-red.svg)](./LICENSE)
[![Assets: CC BY-NC 4.0](https://img.shields.io/badge/Assets-CC%20BY--NC%204.0-blue.svg)](https://creativecommons.org/licenses/by-nc/4.0/)
[![Artwork: All Rights Reserved](https://img.shields.io/badge/Artwork-All%20Rights%20Reserved-990000.svg)](./ASSETS_CREDITS.md)
[![Modpacks: No Cloud Drives](https://img.shields.io/badge/Modpacks-No%20Cloud%20Drives-orange.svg)](./LICENSE)

![Universal Config Brush](docs/cover_16x10.png)

[**中文说明**](#中文说明) | [**English Description**](#english-description)

## 中文说明

**通用配置刷/格式刷（Universal Config Brush）** 是面向 Minecraft `1.20.1`（Forge）科技与自动化模组环境的通用机器配置复制工具，基于 [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore) 开发。支持单点涂抹、按住连刷、3D 范围框选、左 Alt 无指针旋转预设轮盘、实体升级卡/覆盖板/插件/磁盘/染料防刷扣退事务、统一 `Ctrl+Z` 撤回，以及数据包 JSON 白名单热重载。

- **Mod ID**: `config_brush`
- **包名**: `com.oritong.configbrush`
- **当前分支**: `1.20.x`（Minecraft `1.20.1` / Forge `47.2.0`+）

### 版本分支

| 分支 | Minecraft | 加载器 | 构建基线 | 兼容范围 | Java |
| --- | --- | --- | --- | --- | --- |
| `1.20.x` | `1.20.1` | Forge | `47.2.0` | `[47,)` | Java 17 |
| `1.21.x` | `1.21.1` | NeoForge | `21.1.265` | `[21.1.0,)` | Java 21 |

### 依赖说明

| 模组 | 关系 | 兼容范围 | 说明 |
| --- | --- | --- | --- |
| [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore) | 必需 | `[1.0.2,)` | 统一注册、网络通信、配置与提示构建 |
| 其他所有科技与存储模组 | 可选（软依赖） | - | 按 `ModList.isLoaded(...)` 动态加载，未安装不报错 |

### 核心功能

- **10 态动态像素外观与右下角角标**：
  - 空配置显示原色空刷子；潜行吸取的临时配置显示黑色刷子；载入或存入 1–8 号预设时，手持与物品栏贴图同步切换为对应 **红 / 橙 / 黄 / 绿 / 青 / 蓝 / 紫 / 粉** 8 色动态刷子。
  - 有激活配置时，物品栏右下角以 `0.5×` 缩放叠加来源方块的物品角标；物品不可堆叠、无耐久、不可附魔，已加入 `#forge:tools` 标签。
- **三档刷涂模式（优先拦截方块 GUI）**：
  - **单个（Single）**：右键单块刷写，直接作用于带 GUI 的机器方块且不会误开界面。
  - **一直刷（Drag Paint）**：按住右键扫过整排机器持续刷写，按节流间隔分批发送，松开后整次拖拽合并为 **1 条撤回记录**（自动避让 AE2 P2P 与 GTCEu 闪存交互目标）。
  - **范围刷（Box Select）**：首次右键设起点 A，移动准星实时渲染 3D 半透明选框与各兼容方块状态色，再次右键整批应用并合并为 **1 条撤回记录**（右键空气取消起点）。
- **左 Alt 无指针旋转轮盘**：
  - 按住 `左 Alt` 在准星上方弹出 8 槽 HUD 轮盘（不继承 `Screen`、不中断 WASD 移动、通过 Mixin 锁定视角防止松开甩头）。
  - 甩动鼠标或滚动滚轮指向 1–8 号扇区（12 点钟起顺时针），中央同步切换对应颜色动态刷子；轮盘中 `左键` 存入当前配置、`右键` 删除预设、松开 `左 Alt` 载入高亮槽位，且轮盘打开期间可直接按 `Ctrl+Z` 撤回。
- **实时 3D 预览、准星 Diff HUD 与严格跨模组校验**：
  - 准星旁浮窗（3 tick 缓存）与 3D 线框按状态区分配色：青绿（可应用）、浅灰（配置一致）、琥珀黄（部分应用/缺耗材）、橙红（不兼容）。
  - 跨模组与跨机器类型强制校验：模组 A 的配置瞄准或涂抹模组 B 的方块时严格判定为**不兼容**，不会误判为“配置一致”。
- **防刷实体耗材事务与统一 `Ctrl+Z` 撤回**：
  - 严格拆分纯虚拟配置与实体耗材（升级卡、GTCEu 覆盖板、工业先锋插件、SFM 磁盘、染料、荧光墨囊、蜜脾等）；生存模式从背包真实扣除，创造模式跳过扣除且撤回时不退还。
  - 当源机器插件/升级为 0 个并刷向已有插件的目标机器时，会将多余插件从目标机器真实拔出并退回背包（满包安全掉落脚下）。
  - 统一时间线 `Ctrl+Z` 撤回栈（纯内存玩家表，退出自动清理，不写入存档）同时覆盖单涂、连刷整排、框选整批、误删/覆写预设与误清当前配置；撤回机器时仅退还从原方块中真实拔出的物品，拆机或提前抠卡不刷物品。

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

合成配方：工作台 3×3 斜向摆放（左下 `#forge:rods/wooden`、正中 `#forge:ingots/copper`、右上 `minecraft:dried_kelp`）。

### 已适配模组与范围

完整类名、桥接方式与支持项见 [COMPAT_STATUS.md](src/main/java/com/oritong/configbrush/compat/modded/COMPAT_STATUS.md)（本分支已移除 Modern Industrialization 现代工业化兼容）：

- **原版 `1.20.1`（内置，`priority = 300`）**：告示牌/悬挂告示牌（正反面文字与颜色；发光实扣 `glow_ink_sac`，打蜡实扣 `honeycomb`）、中继器（刻数）、比较器（模式）、音符盒（音高）。
- **GregTech CEu Modern（`gtceu`，`priority = 1000`）**：
  - **常规机器与管道（`ICopyable`）**：直接桥接 GTCEu 原生 `copyConfig` / `pasteConfig` / `getItemsRequiredToPaste`，支持 `MetaMachine` 与 `PipeBlockEntity` 的朝向（含相对朝向旋转）、物品/流体自动输出与允许输出面输入、静音、编程电路、管道连接/封堵以及六面覆盖板（耗材实扣与撤销支持）。
  - **闪存模式（`IDataStickInteractable`）**：在实现闪存接口的机器、舱室与覆盖板上直接作为原生 `gtceu:data_stick` **闪存**使用，已覆盖 `MEInputBusPartMachine`（`MEInputBus`）、`MEInputHatchPartMachine`（`MEInputHatch`）、`MEPatternBufferPartMachine` / `MEPatternBufferProxyPartMachine`（`pos` 绑定）、`ComputerMonitorCover`（`computer_monitor_cover_config`）、`WirelessTransmitterCover`（坐标/面/维度绑定）及未来同类附属。闪存数据独立存储在刷子 NBT 的 `config_brush_gtceu_data_stick` 字段中，不覆盖普通配置与 8 个预设槽位；尊重 GTCEu `MachineOwner` 权限检查。
- **Oritech（`oritech`，基于 `vaartemis/oritech-forge-1.20.1`）**：
  - `MachineBlockEntity`：`inventoryInputMode`（`getInventoryInputMode`）、`currentColor`（`getCurrentColor` / `setCurrentColor`）、`disabledViaRedstone`。
  - `ItemFilterBlockEntity`：1.20.1 NBT（`whitelist` / `useNbt` / `useComponents` / `filterItems`）及 `SyncType.GUI_OPEN` 客户端同步。
  - `RedstoneAddonBlockEntity`：`activeMode` / `monitoredSlot` 及 `sendDataToClient()` 同步。
- **其他原生配置卡 / 底层 API 桥接（`priority = 1000`）**：
  - **AE2 生态**（`ae2` 及 `ExtendedAE` / `AdvancedAE` 等附属）：支持配置项、优先级、幽灵过滤、P2P 内存卡模式与升级卡实扣实拔。
  - **Mekanism 生态**（`mekanism` 及附属）：桥接 `IConfigCardAccess`，支持六面 IO、自动弹出、红石控制、转储模式 + 升级实扣实拔。
  - **Industrial Foregoing**（含附属）、**Super Factory Manager（`sfm`）**。
- **其他科技与存储专属适配器（`priority = 1000`）**：
  - Hostile Neural Networks、Productive Bees、Functional Storage、Sophisticated Storage、LaserIO、Ender Storage、DimStorage、Extreme Reactors、Actually Additions、Immersive Engineering、Create、Flux Networks、Refined Storage、Pipez、Ender IO、Powah!、Iron Furnaces、Modular Routers、PneumaticCraft、Just Dire Things。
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

1. 确保本地已安装 **Java 17**，并在 `libs/` 或同级目录 `../ChocoMochaCore/build/libs/`（或 `../ChocoMochaCore/repo/build/libs/`）准备好 `chocomocha_core-forge-1.20.1-1.0.2.jar`（也可通过 `-PchocoCoreJar=/path/to/jar` 指定路径）。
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
- **移植与特别条款**：停更或超 6 个月未更新可依条款 6 自由移植（须沿用本协议且不含第 3 条宣传图），维护期向后移植及特殊授权请联系 `oritong@outlook.com`。另见条款 8“混蛋条款（Don't Be a Jerk）”与条款 7 版本/语言说明。

## English Description

**Universal Config Brush** is a cross-mod configuration copy-and-apply tool for Minecraft `1.20.1` (Forge), built on [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore). It provides single-block painting, hold-to-drag painting, 3D box selection, a pointerless Left-Alt radial preset wheel, anti-dupe consumable transactions, unified `Ctrl+Z` undo, and hot-reloadable datapack whitelists.

- **Mod ID**: `config_brush`
- **Package**: `com.oritong.configbrush`
- **Current Branch**: `1.20.x` (Minecraft `1.20.1` / Forge `47.2.0`+)

### Branches

| Branch | Minecraft | Loader | Build Baseline | Supported Range | Java |
| --- | --- | --- | --- | --- | --- |
| `1.20.x` | `1.20.1` | Forge | `47.2.0` | `[47,)` | Java 17 |
| `1.21.x` | `1.21.1` | NeoForge | `21.1.265` | `[21.1.0,)` | Java 21 |

### Dependencies

| Mod | Relation | Version Range | Notes |
| --- | --- | --- | --- |
| [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore) | Required | `[1.0.2,)` | Registry, networking, config, and tooltip helpers |
| All other tech & storage mods | Optional | - | Loaded dynamically behind `ModList.isLoaded(...)` |

### Supported Mods Highlights (1.20.1 Forge)

Modern Industrialization has been removed from this branch. See [COMPAT_STATUS.md](src/main/java/com/oritong/configbrush/compat/modded/COMPAT_STATUS.md) for the full adapter matrix:

- **GregTech CEu Modern (`gtceu`, `priority = 1000`)**:
  - **Machines & Pipes (`ICopyable`)**: Native `copyConfig` / `pasteConfig` / `getItemsRequiredToPaste` bridge covering `MetaMachine` and `PipeBlockEntity` (facing with relative rotation, item/fluid auto-output and allow-input-from-output, muffled, programmed circuit, pipe connections/blocked sides, and 6-face covers with consumable transactions and undo).
  - **Data Stick Mode (`IDataStickInteractable`)**: Acts directly as a virtual `gtceu:data_stick` on `MEInputBusPartMachine`, `MEInputHatchPartMachine`, `MEPatternBufferPartMachine`, `MEPatternBufferProxyPartMachine`, `ComputerMonitorCover`, `WirelessTransmitterCover`, and any addon implementing `IDataStickInteractable`. Stored independently in `config_brush_gtceu_data_stick` NBT without overwriting normal brush configs or the 8 presets.
- **Oritech (`oritech`, `vaartemis/oritech-forge-1.20.1`)**:
  - Supports `MachineBlockEntity`, `ItemFilterBlockEntity` (1.20.1 `saveWithoutMetadata()` / `load(CompoundTag)` + `GUI_OPEN` sync), and `RedstoneAddonBlockEntity` (`sendDataToClient()` sync).
- **AE2, Mekanism, Industrial Foregoing, SFM, and more**: See [COMPAT_STATUS.md](src/main/java/com/oritong/configbrush/compat/modded/COMPAT_STATUS.md).

### Building

1. Make sure **Java 17** is installed and `chocomocha_core-forge-1.20.1-1.0.2.jar` is placed in `libs/`, `../ChocoMochaCore/build/libs/`, or `../ChocoMochaCore/repo/build/libs/` (or pass `-PchocoCoreJar=/path/to/jar`).
2. Run from the repository root:

```bash
./gradlew test build
```

Output JARs are generated in `build/libs/`.

### License & Artwork Notice

This project is licensed under the **Choco Mocha Multi-License v1.0** (effective 2026-12-20; see [LICENSE](LICENSE) and the [official bilingual text](https://oritong.github.io/#/wiki/choco-mocha/multi-license) — the English version prevails). Source & `data/` use **MITNC-1.0** (MIT + NO CLAUDE), `assets/` textures use **CC BY-NC 4.0** (with modpack exception, **no cloud-drive hosting**), and cover art/logos are **All Rights Reserved** (see [ASSETS_CREDITS.md](ASSETS_CREDITS.md)).
