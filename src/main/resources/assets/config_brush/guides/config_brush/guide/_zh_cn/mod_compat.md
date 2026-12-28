---
navigation:
  title: 模组兼容说明
  icon: universal_config_brush
  position: 30
---

# 模组兼容说明

通用配置刷内置了原版方块、数据包白名单以及主流科技/存储模组的纯软依赖适配器，无需强制安装任何前置科技模组即可运行。

<OptionalSection modId="ae2">

## 应用能源 2（Applied Energistics 2）

- **单面板精准框选与复制**：瞄准线缆总线上的面板部件（如 ME 接口、输出总线、输入总线、存储总线、样板供应器等）时，只框选并复制准星指向的那一个面板，不再误框整个 6 面线缆方块。
- **P2P 原版内存卡行为**：瞄准任意 P2P 通道（包括 MAE2 多路 P2P、样板 P2P 等附属 P2P）时，潜行右键与右键直接走 AE2 原版内存卡的频段绑定与输出端粘贴逻辑。
- **升级卡同步**：实体升级卡通过自动装填安全同步，撤回时准确退还。

</OptionalSection>

<OptionalSection modId="gtceu">

## 格雷科技现代版（GTCEu Modern）

- **常规机器与管道（`ICopyable`）**：直接桥接 GTCEu 原生 `copyConfig` / `pasteConfig`，支持朝向（含相对朝向旋转）、物品/流体自动输出与允许输出面输入、静音、编程电路、管道连接/封堵与六面覆盖板。
- **闪存模式（`IDataStickInteractable`）**：在 ME 输入总线/输入仓、ME 样板总成/代理、监控覆盖板与无线发射覆盖板等实现闪存接口的机器/舱室/覆盖板上，直接作为 `gtceu:data_stick` 闪存使用（数据独立存储在刷子 NBT 中，不覆盖普通配置与 8 个预设槽位）。
- **机器配置**：支持输出朝向（含相对朝向映射）、自动输出开关、物品/流体槽位锁定与容量限制、多方块激活形态，以及升级、红石模块、超频模块和机壳升级同步。

</OptionalSection>

## 支持的模组生态

安装对应模组后适配器会自动启用：

- **物流与存储**：Applied Energistics 2（含 ExtendedAE / AdvancedAE / MegaCells / MAE2）、Refined Storage 2、Functional Storage、Sophisticated Storage、LaserIO、Pipez、EnderStorage、DimStorage、Super Factory Manager。
- **科技与自动化**：Modern Industrialization（含 Extended Industrialization）、Mekanism、Create、Industrial Foregoing、Ender IO、Flux Networks、Powah、Oritech、PneumaticCraft、Modular Routers、Hostile Neural Networks、Productive Bees、Extreme Reactors、Actually Additions、Immersive Engineering、Iron Furnaces、Just Dire Things。
- **通用前置与数据包扩展**：Titanium、McJtyLib、CyclopsCore，以及位于 `data/<namespace>/config_brush/whitelists/` 的自定义 JSON 白名单规则。
