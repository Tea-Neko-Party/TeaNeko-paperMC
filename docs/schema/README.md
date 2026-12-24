# 玩法策划与归档

`docs/schema/` 用于维护玩法策划。**策划器负责设计和修订，开发器负责核对实现情况、归纳和归档。**

## 策划交接

策划器写清玩家操作、玩法规则和预期结果。分批实现的内容按功能分节，便于开发器逐项核对。策划定稿或列入开发计划后，仍保留在当前策划中，交由开发器确认实现情况。

## 开发器归档规则

开发器完成一批功能或整理现有策划时，对照实际代码和验证记录，按功能处理。

| 核对结果 | 处理方式 |
| --- | --- |
| 已实现 | 由开发器归档，保留原设计及对应的实现或验证记录链接。整篇内容均已实现时，可整篇归档。 |
| 部分实现 | 只归档已实现的部分。未实现的规则、数值和示例继续保留，必要时链接已归档的前置功能。 |
| 未实现或尚未核实 | 保留在当前策划中，待开发器后续核对。 |

归档时由开发器同步更新目录和相关文档的引用，确保仍能查到原设计。部署进度和待做的实机验收单独记录，避免与功能实现状态混淆。

## 策划目录

2026/12/24，开发器核对首批三种作物并[归档已实现规则](old/selection/README.md)。[操作说明](../crop-breeding.md)和[验收记录](../crop-selection-validation.md)对应 [MC-1.4.0](../changelog/MC-1.4.0.md) 的选育规则。下列左栏保留后续提案和完整试算，涉及多批的示例沿用原设计。

| 待继续策划 | 已实现的前置规则 |
| --- | --- |
| [在架上救草](breeding-field.md#在架上救草)、[作物架与高级种植](breeding-field.md#作物架与前中期高级种植) | [杂交架配方、扩建与旧架](old/selection/rack-recipe.md)、[开田、搭架与接粉](old/selection/breeding-field.md) |
| [后续投入和育成时间](crop-balance-200.md) | [100 点安全、200 点封顶](old/selection/crop-balance-200.md) |
| [纺线花配对、移架和加工](crop-breeding.md) | [三种作物杂交表与预览](old/selection/crop-breeding.md) |
| [育种剂、物种难度与培养时间试算](crop-levels.md) | [潜力 0～21 级和突破率](old/selection/crop-levels.md) |
| [后期高级种子与纺线花示例](crop-genetics.md) | [三维遗传、收益和留种](old/selection/crop-genetics.md) |
| [回弹的后续效果、捻度与工具配合](crop-traits.md) | [共用和专属特性](old/selection/crop-traits.md) |
| [特殊植物、救草工具与成本](crop-growth.md) | [时长、三级杂草与一般处理](old/selection/crop-growth.md) |
| [穗刷、猫尾栽培盆、工坊与批量生产](neko-tech-origin.md) | [从麦田起步](old/selection/README.md#从麦田起步) |

## 早期归档

2026/12/23 按 [MC-1.3.1](../changelog/MC-1.3.1.md) 核对的记录包括[硝磷基肥与旧架迁移](old/breeding-field.md)、[空田接粉与配对](old/crop-breeding.md)、[四个位点与形态](old/crop-genetics.md)、[独立收种和产物](old/crop-harvest.md)、[第一株双尾麦与手册](old/neko-tech-origin.md)。这些文档保留当时的玩法。
