---
navigation:
  title: 通用配置刷/格式刷
  icon: universal_config_brush
  position: 0
item_ids:
  - config_brush:universal_config_brush
---

# 通用配置刷/格式刷

<RecipeFor id="config_brush:universal_config_brush" />

## 基础操作

| 操作 | 效果 |
| --- | --- |
| **潜行 + 右键方块** | 吸取配置 |
| **右键方块** | 应用当前配置 |
| **潜行 + 右键空气** | 清空当前配置 |
| **潜行 + 左键** | 切换涂刷模式 |
| **按住 <KeyBind id="key.config_brush.radial_menu" />** | 打开 8 槽预设轮盘 |
| **潜行 + 滚轮** | 快速切换已保存的预设 |
| **Alt + R** | 切换相对朝向映射 |
| **Alt + C** | 切换自动装填耗材 |
| **<KeyBind id="key.config_brush.undo" />** | 撤回上一次涂刷 |

> 同一格内有多个部件（如线缆面板、堆叠管道）时，直接瞄准目标部件即可单独吸取或应用。

## 涂刷模式

手持 <ItemLink id="config_brush:universal_config_brush" /> 时 **潜行 + 左键** 循环切换：

- **单个**：每右键一次应用一个目标。
- **一直刷**：按住右键扫过多个目标连续应用，松手后整次涂刷合并为一次撤回。
- **范围刷**：先后右键两个对角点，批量应用选区内的兼容方块；选定起点后右键空气或潜行右键可取消。

## 预设轮盘

按住 <KeyBind id="key.config_brush.radial_menu" /> 呼出轮盘并移动视角指向槽位：

- **左键**：将当前配置存入该槽位。
- **右键**：清空该槽位。
- **R / C**：在轮盘内直接切换相对朝向映射 / 自动装填耗材（松开 Alt 不会误切预设）。
- **松开按键**：载入指向槽位的配置。

## 预览线框

| 颜色 | 状态 |
| --- | --- |
| <Color id="green">绿色</Color> | 可应用 |
| <Color id="gray">灰色</Color> | 配置已一致，无需改动 |
| <Color id="yellow">黄色</Color> | 可应用基础设置，背包缺少所需配件 |
| <Color id="red">红色</Color> | 目标不兼容 |
| <Color id="aqua">青色</Color> | 潜行时的吸取预览，显示即将复制的目标 |
