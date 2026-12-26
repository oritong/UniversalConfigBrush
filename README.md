# Universal Config Brush

[![Multi-License: v1.0](https://img.shields.io/badge/Multi--License-v1.0-6f42c1.svg)](https://oritong.github.io/#/wiki/choco-mocha/multi-license)
[![License: MITNC-1.0](https://img.shields.io/badge/License-MITNC--1.0-red.svg)](./LICENSE)
[![Assets: CC BY-NC 4.0](https://img.shields.io/badge/Assets-CC%20BY--NC%204.0-blue.svg)](https://creativecommons.org/licenses/by-nc/4.0/)
[![Artwork: All Rights Reserved](https://img.shields.io/badge/Artwork-All%20Rights%20Reserved-990000.svg)](./LICENSE)
[![Modpacks: No Cloud Drives](https://img.shields.io/badge/Modpacks-No%20Cloud%20Drives-orange.svg)](./LICENSE)

[**中文说明**](#中文说明) | [**English Description**](#english-description)

---

## 中文说明

**通用配置刷（Universal Config Brush）** 是面向科技与自动化模组环境的通用配置复制工具，基于 [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore) 开发，支持单点涂抹、按住连刷、3D 范围框选、左 Alt 无指针旋转预设轮盘、实体升级卡实扣实退事务与统一时间线 `Ctrl+Z` 撤回。

- **Mod ID**: `config_brush`
- **包名**: `com.oritong.configbrush`
- **当前分支**: `1.21.x`（Minecraft `1.21.1` / NeoForge `21.1.0+`）

### 版本分支

| 分支 | Minecraft | 加载器 | 构建基线 | 兼容范围 | Java |
| --- | --- | --- | --- | --- | --- |
| `1.21.x`（默认） | `1.21.1` | NeoForge | `21.1.265` | `[21.1.0,)` | Java 21 |
| `1.20.x`（计划中） | `1.20.1` | Forge | - | - | Java 17 |

### 依赖与联动

| 模组 | 关系 | 兼容范围 | 说明 |
| --- | --- | --- | --- |
| [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore) | 必需 | `[1.0.2,)` | 注册、网络、配置与提示封装 |
| 原版 `1.21` 方块 | 内置 | - | 合成器锁格、告示牌/悬挂告示牌、中继器、比较器、音符盒 |
| 科技模组软依赖 | 可选 | - | AE2（含 ExtendedAE / AdvancedAE）、Mekanism（含附属）、Modern Industrialization（含 Extended Industrialization）、Create、Flux Networks、Refined Storage 2、Industrial Foregoing、Hostile Neural Networks、Productive Bees、Functional Storage、Sophisticated Storage、LaserIO、Ender Storage、DimStorage、Extreme Reactors、Actually Additions、Immersive Engineering、Pipez、Ender IO、Oritech、Powah!、Iron Furnaces、Modular Routers、PneumaticCraft、Just Dire Things（详见 [COMPAT_STATUS.md](src/main/java/com/oritong/configbrush/compat/modded/COMPAT_STATUS.md)） |
| 公共前置基类软依赖 | 可选 | - | Titanium、McJtyLib、CyclopsCore（均按加载状态动态启用，缺省零报错） |

### 核心功能

- **当前配置与 8 格预设分离**：吸取的临时配置存入 `activeConfig`，不会覆盖 8 个预设槽位；物品栏与手持外观随空/已复制状态切换，右下角以 0.5 倍缩放显示来源机器小角标，并加入 `#c:tools` 标签。
- **三档涂抹模式**：支持**单个（Single）**、**一直刷（Drag Paint，单次拖刷合并为一条撤回记录）** 与 **范围刷（Box Select，两点拉框 3D 预览，整批合并为一条撤回记录）**。
- **左 Alt 无指针旋转轮盘**：按住 `左 Alt` 在准星上方弹出 HUD 轮盘，锁定视角但不中断 WASD 移动，甩动鼠标按 12 点钟起顺时针切换 0–7 号预设槽位，中央同步切换 8 色像素刷子状态。
- **实体耗材事务与防刷撤回**：严格区分纯虚拟配置与实体耗材（升级卡、荧光墨囊、蜜脾等）；生存模式下从背包实际扣除，撤回时仅退还从目标机器中真实拔出的物品，拆机或提前抠卡不会刷物品，背包满时安全掉落在脚下。
- **统一时间线 `Ctrl+Z` 撤回**：单点刷写、整排连刷、框选批处理、误删/覆写预设以及误清当前配置全部纳入同一撤回栈（纯内存玩家附件，不写入存档），轮盘打开期间也可直接按 `Ctrl+Z` 恢复。
- **数据包 JSON 白名单热重载**：支持通过 `data/<namespace>/config_brush/whitelist/*.json` 扩展任意模组方块并随 `/reload` 热重载同步至客户端；引擎内置全局黑名单（拦截 `Items`、`Inventory`、`Energy`、`Fluids`、`ForgeCaps`、`neoforge:attachments`、`Owner` 等）、禁通配符、集合上限（≤ 64）与幽灵槽数量抹平为 1。

### 操作说明

| 操作 | 按键 | 说明 |
| --- | --- | --- |
| 吸取配置 | `潜行 + 右键机器` | 吸取配置到当前激活槽，不覆盖 8 格预设 |
| 清空当前 | `潜行 + 右键空气` | 擦空当前配置，保留 8 格预设（可撤回） |
| 涂抹 / 定点 | `右键` / `按住拖动` | 按当前模式单涂、连刷或设定框选角点 A/B |
| 切换模式 | `潜行 + 左键` | 循环切换 `单个` → `一直刷` → `范围刷`（潜行左键拦截破坏方块） |
| 快切预设 | `潜行 + 鼠标滚轮` | 顺/逆时针快切 0–7 号预设并加载 |
| 轮盘选槽 | 按住 `左 Alt` + 移动鼠标 | 呼出 HUD 轮盘，松开即载入高亮槽位 |
| 存/删预设 | 轮盘中 `左键` / `右键` | 存入当前配置或删除高亮预设槽位（均可撤回） |
| 统一撤回 | `Ctrl + Z` | 撤回最近一次刷写、批处理或预设误操作 |

合成配方：工作台 3×3 斜向摆放（左下 `#c:rods/wooden`、正中 `#c:ingots/copper`、右上 `minecraft:dried_kelp`）。

### 数据包白名单规则示例

将规则文件放在 `data/<namespace>/config_brush/whitelist/<rule>.json`：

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

### 服务端配置

配置文件位于世界存档的 `serverconfig/config_brush-server.toml`：

- `maxBoxSideLength`（默认 `16`）：范围刷单边最大长度。
- `maxBatchBlockCount`（默认 `512`）：单次框选最大方块数。
- `dragPaintTickCooldown`（默认 `2`）：一直刷批量发包节流间隔（tick）。
- `undoHistorySize`（默认 `5`）与 `undoExpireSeconds`（默认 `300`）：撤回栈容量与超时时间。
- `allowConsumableAutoInsert`（默认 `true`）：是否允许自动扣除并装填实体耗材。
- `disabledAdapters` / `globalBlockedBlocks`：禁用指定适配器或全局屏蔽方块 ID。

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
- **封面图、图标与宣传素材**：**保留所有权利（All Rights Reserved）**，禁止未经书面许可复制、再分发、修改、描图、转载、用于其他项目或 AI 训练；在署名 `oritong` 并附官方页面链接的前提下，允许在非商业介绍/评测/游玩视频与图文内容中原样展示。
- **成品 `.jar` 与整合包分发**：允许在 CurseForge、Modrinth、Technic、FTB、GitHub 等整合包平台收录，或直接打包未修改的 `.jar` 分发整合包，但**严禁通过任何网盘/云存储（如百度网盘、夸克网盘、123云盘、Google Drive、Mega、MediaFire 等）托管或分发**，且禁止未经许可单独转载 `.jar`。
- **移植与特别条款**：停更或超 6 个月未更新可依条款 6 自由移植（须沿用本协议且不含第 3 条宣传图），维护期向后移植（降版本移植）及特殊授权请联系 `oritong@outlook.com`。另见条款 8“混蛋条款（Don't Be a Jerk）”与条款 7 版本/语言说明。

---

## English Description

**Universal Config Brush** is a cross-mod configuration copy-and-apply tool built on [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore), featuring single-block painting, hold-to-drag strokes, 3D box selection, a pointerless Left-Alt radial preset wheel, anti-dupe physical consumable transactions, and unified `Ctrl+Z` undo.

- **Mod ID**: `config_brush`
- **Package**: `com.oritong.configbrush`
- **Current Branch**: `1.21.x` (Minecraft `1.21.1` / NeoForge `21.1.0+`)

### Branches

| Branch | Minecraft | Loader | Build Baseline | Supported Range | Java |
| --- | --- | --- | --- | --- | --- |
| `1.21.x` (default) | `1.21.1` | NeoForge | `21.1.265` | `[21.1.0,)` | Java 21 |
| `1.20.x` (planned) | `1.20.1` | Forge | - | - | Java 17 |

### Dependencies & Compatibility

| Mod | Relation | Version Range | Notes |
| --- | --- | --- | --- |
| [Choco Mocha Core](https://github.com/oritong/ChocoMochaCore) | Required | `[1.0.2,)` | Registry, networking, config, and tooltip helpers |
| Vanilla `1.21` Blocks | Built-in | - | Crafter slot locks, Signs & Hanging Signs, Repeater, Comparator, Note Block |
| Tech Mod Adapters | Optional | - | AE2 (with ExtendedAE / AdvancedAE), Mekanism (and addons), Modern Industrialization (with Extended Industrialization), Create, Flux Networks, Refined Storage 2, Industrial Foregoing, Hostile Neural Networks, Productive Bees, Functional Storage, Sophisticated Storage, LaserIO, Ender Storage, DimStorage, Extreme Reactors, Actually Additions, Immersive Engineering, Pipez, Ender IO, Oritech, Powah!, Iron Furnaces, Modular Routers, PneumaticCraft, Just Dire Things (see [COMPAT_STATUS.md](src/main/java/com/oritong/configbrush/compat/modded/COMPAT_STATUS.md)) |
| Shared Library Adapters | Optional | - | Titanium, McJtyLib, CyclopsCore (loaded dynamically behind `ModList` guards) |

### Features

- **Separate Active Config & 8 Preset Slots**: Sampling a machine writes to `activeConfig` without overwriting saved presets. The brush switches between empty and loaded textures, displays a 0.5x source-machine icon in the bottom-right corner, and carries the `#c:tools` tag.
- **Three Application Modes**: **Single**, **Drag Paint** (entire drag stroke merges into one undo entry), and **Box Select** (two-corner 3D wireframe preview with single-entry batch undo).
- **Pointerless Left-Alt Radial Wheel**: Holding `Left Alt` opens a HUD-only radial menu that locks camera rotation while keeping WASD movement active. Flicking the mouse selects slots 0–7 clockwise from 12 o'clock with matching 8-color animated brush icons at the center.
- **Transactional Physical Consumables**: Splits virtual config from real items (upgrade cards, glow ink sacs, honeycomb, etc.). Survival mode deducts real items from inventory; undo refunds only items physically extracted back from unchanged target blocks and safely drops overflow at the player's feet.
- **Unified `Ctrl+Z` Timeline Undo**: Covers single edits, drag strokes, box batches, preset overwrites/deletions, and accidental brush clears using an in-memory player attachment (never serialized into world saves). Works even while the radial wheel is open.
- **Hot-Reloadable Datapack Whitelist**: Add custom block rules via `data/<namespace>/config_brush/whitelist/*.json` and reload live with `/reload`. Built-in validation blocks inventory/energy/fluid/capability keys, wildcards, collections larger than 64 entries, and flattens ghost filter item counts to 1.

### Controls

| Action | Input | Behavior |
| --- | --- | --- |
| Sample Config | `Sneak + Right-Click Block` | Copies target configuration into `activeConfig` |
| Clear Active | `Sneak + Right-Click Air` | Clears `activeConfig` while keeping all 8 presets (undoable) |
| Apply / Select | `Right-Click` / `Hold Drag` | Applies in Single/Drag mode or sets Box corners A/B |
| Cycle Mode | `Sneak + Left-Click` | Cycles `Single` → `Drag Paint` → `Box Select` (blocks breaking machines) |
| Quick Preset | `Sneak + Mouse Scroll` | Cycles presets 0–7 without scrolling the hotbar |
| Radial Menu | Hold `Left Alt` + Move Mouse | Highlights preset slots; release to load into `activeConfig` |
| Save / Delete | `LMB` / `RMB` in Radial | Saves `activeConfig` to slot or clears slot (undoable) |
| Undo | `Ctrl + Z` | Reverts the latest world edit or preset change |

Recipe: 3×3 diagonal crafting (`#c:rods/wooden` bottom-left, `#c:ingots/copper` center, `minecraft:dried_kelp` top-right).

### Datapack Whitelist Example

Place rule files under `data/<namespace>/config_brush/whitelist/<rule>.json`:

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

### Server Configuration

Generated per-world at `serverconfig/config_brush-server.toml`:

- `maxBoxSideLength` (default `16`): Maximum side length for 3D box selection.
- `maxBatchBlockCount` (default `512`): Maximum block volume per box apply.
- `dragPaintTickCooldown` (default `2`): Server-side tick throttle for drag-paint batches.
- `undoHistorySize` (default `5`) and `undoExpireSeconds` (default `300`): Undo stack size and expiry.
- `allowConsumableAutoInsert` (default `true`): Master switch for automatic consumable insertion.
- `disabledAdapters` / `globalBlockedBlocks`: Disable specific adapter IDs or block IDs globally.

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
- **Cover Art, Logo & Promotional Media**: **All Rights Reserved** — copying, redistribution, editing, tracing, re-uploading, reuse in other projects, or AI training is prohibited without prior written permission (limited non-commercial showcase & review exception applies to unmodified display with credit to `oritong` and an official project link).
- **Compiled `.jar` & Modpack Distribution**: Allowed in modpacks on CurseForge and non-CurseForge modpack platforms (Modrinth, Technic, FTB, GitHub, etc.) or direct unmodified bundling, strictly provided the modpack is **not** hosted on or distributed through any cloud storage/file-hosting drive. Standalone re-uploads without permission are prohibited.
- **Porting & Special Clauses**: Porting rules, PR licensing, version applicability (governed by each release's bundled `LICENSE`), contact (`oritong@outlook.com`), and Section 8 ("Don't Be a Jerk" ARR override) are detailed in [LICENSE](LICENSE).
