# 作物 ESC 接入指南

给现有作物加一个属性、一个基因位点或一条繁育规则，只需在扫描范围内贡献 [ICropFamily](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/ICropFamily.java)。仅提供规则时让 `species()` 返回空列表。新增物种及配套物品时，再按[物种与物品登记](crop-breeding.md#扩展与存档)接入。

本页描述 [MC-1.4.0](changelog/MC-1.4.0.md) 引入的作物 ESC 接口。内置小麦、蒲公英和双尾麦使用[潜力、三项点数和特性](crop-breeding.md#看苗和留种)完成普通选育。

## 实体和组件

[Core ESC](../src/main/java/org/zexnocs/teaneko/core/esc/README.md) 负责按组件匹配和执行系统。田块仍由 `CropField` 管理，到期唤醒、播种、收获和查看菜单时才计算，没有新增逐刻扫描。

| 对象 | 身份与存储 | 开发时怎样用 |
| --- | --- | --- |
| [ICropPlant](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/ICropPlant.java) | 每次播种或自然出苗获得独立 UUID。植株另有种植时间，出生记录留在田块里。 | 直属留种时读取 `plant.strain()` 和 `plant.components()`。 |
| [CropStrain](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/CropStrain.java) | `id()` 是物种标识。同一物种可能有不同品系。 | 物种和完整组件共同决定品系是否相等。用 `strain.with(key, value)` 生成新快照。 |
| `CULTIVATION` | 潜力等级、未计生长加成的基础秒数。 | 用 `potential()`、`limit()` 和 `growthMillis()` 取得本粒种子的等级、当前上限与无干扰时长。 |
| `STATS`、`TRAITS` | 三个独立点数和最多两个已获得的特性。 | `growth()`、`yield()`、`resistance()` 读取点数，`level(id)` 对未获得的特性返回零。专属特性同时决定外观。 |
| `HISTORY` | 仅原有存档携带，保留旧点数、性状和四个位点。 | 读取旧种时投影到新规则。新种与普通杂交无需旧位点，附加系统不能写入历史记录。 |
| [CropAttribute<T>](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/CropAttribute.java) | 品系携带的可选组件。声明包含稳定标识、不可变值类型、适用物种、编解码和一行说明。 | 说明自动出现在种子、田间品系和邻株观察中。普通产物不携带品系。 |

组件声明对象由作物族复用。`Set.of()` 表示通用属性，也可给出指定物种的 `NamespacedKey` 集合。不同模块重复注册同一标识、用另一份声明读取同名组件、引用未知物种或依赖未注册组件都会报错。

## 示例：增加一对可遗传的基因

以下示例仅用于开发。把 `initial.with(MARK, CropGenes.Pair.CARRIER)` 用作目标物种的新初始品系，即可让新种源携带该标记。旧种子保持原样。以下系统在双亲都携带此位点时，按现有显隐性算法各取一份。

```java
package org.zexnocs.teaneko.mc.feature.example;

import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.esc.EscSystem;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropAttribute;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;

import java.util.List;
import java.util.Set;

@Component
public final class MarkFamily implements ICropFamily {
    public static final CropAttribute<CropGenes.Pair> MARK = new CropAttribute<>(
            "example:mark", CropGenes.Pair.class, Set.of(),
            CropGenes.Pair::name, CropGenes.Pair::valueOf, value -> switch (value) {
                case DOMINANT -> "标记位点 · 显性纯合";
                case CARRIER -> "标记位点 · 杂合";
                case RECESSIVE -> "标记位点 · 隐性纯合";
            });

    @Override
    public List<CropSpecies> species() {
        return List.of();
    }

    @Override
    public List<CropAttribute<?>> attributes() {
        return List.of(MARK);
    }

    @Override
    public List<EscSystem<CropStrain, CropCross.Parents, CropStrain>> inheritanceSystems() {
        return List.of(new EscSystem<>("example:inherit_mark", 0, Set.of(CropStrain.CULTIVATION),
                (child, parents, result) -> {
                    var a = parents.first().components().find(MARK);
                    var b = parents.second().components().find(MARK);
                    if (a.isEmpty() || b.isEmpty()) {
                        return result;
                    }
                    return result.with(MARK, a.get().combine(b.get(), parents.random()));
                }));
    }
}
```

这里 `requires` 匹配的是**子代起始快照**。为了让尚无标记的子代也能遗传，示例仅要求每粒种子都有的栽培组件，再分别读取双亲的可选标记。若想让标记只在指定物种上生效，缩小组件的适用范围，并在写入前用 `MARK.appliesTo(child.species())` 判断。

## 选择系统入口

| 开发目标 | 注册位置 | 系统读取的实体和上下文 | 结果 |
| --- | --- | --- | --- |
| 调整有种可收时多得一粒的概率或相邻架子缩时 | [CropSpecies.Effect](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/CropSpecies.java) 放入物种的 `bonusSeedPercent` 或 `pollenSeconds` | 当前品系和初始整数 | 额外一粒概率按百分数，缩时按整数秒计算。多个成熟邻株取最大缩时，结果必须小于 10 秒。现有小麦分蘖和蒲公英绒长见 [NekoCrops](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/NekoCrops.java)。 |
| 调整异种杂交、回交机会 | `chanceSystems()` | 当前亲本和 `CropCross.Partner` 中的另一方、目标物种、亲本数、当前一侧 | 返回 `CropCross.Chances`。图鉴预测和实际抽取共用。 |
| 决定自然子代的附加属性和基因 | `inheritanceSystems()` | 子代初始快照和 `CropCross.Parents` 中实际抽中的两株亲本、亲本数及随机源 | 在目标物种的默认附加组件上继续计算。包括同种选育。 |
| 逐粒决定收获种子的附加属性 | `seedSystems()` | 原植株和 `ICropPlant.Seed` 中从零开始的序号及随机源 | 每粒先独立判普通新增特性，再由系统修改附加组件。相同品系合堆。 |

[CropSystems](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropSystems.java) 在 Spring 装配作物族时完成校验和编排。每条链中优先级大的系统先执行，同优先级按标识升序。系统接收固定的实体快照和上一步结果，叠加修改时从 `result` 继续。自然遗传和直属留种阶段仅修改附加组件，已经计算好的物种、潜力、时长、三项基础值和特性保持一致。

### 杂交与回交

[CropCross](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/CropCross.java) 声明无序亲本对、新物种和基础突变概率。异种配对按第一、第二亲本分别执行一次概率系统。已声明配对使用登记顺序，未声明配对使用传入的邻格顺序。通过 `partner.first()` 判断当前实体属于哪一侧。

`Chances(hybrid, first)` 先决定是否形成注册的新品种，再用 `first` 分配剩余机会。例如 `new CropCross.Chances(0.6, 0.75)` 对应新品种 60%、第一亲本物种 30%、第二亲本物种 10%。没有声明新品种时 `partner.target()` 为空，`hybrid` 必须为 0，仍可调整回交偏向。同种选育直接保留物种。已登记新物种的配对在概率系统之后加入双亲中较高的易变等级加成，锁变优先将新物种机会归零。

[CropSelection](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropSelection.java) 以当前选中的亲本对和目标物种为输入。起始潜力由 `CropPotential` 分配，三项各由 `CropVariation` 计算基准和补正，`CropTraits` 负责继承与突破变化。新物种固定从 0 级开始。实抽和手册共用这些分布，附加位点的遗传系统仅在实际出苗时运行。

[CropForecast](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropForecast.java) 的 `perCheck()` 是每次检测直接得到该物种的机会，`chance()` 是已经出苗后该物种的占比。`levels()`、`breakthrough()` 和 `special()` 都以已经得到该物种为条件。汇总多对亲本时保留每对出苗率的权重。

### 留种与重试

系统应是可重复的同步计算。物种效果和概率系统不抽随机数。出苗与留种使用上下文提供的随机源，不读取系统时钟或另建随机源。收获时使用由植株 UUID 派生的序列判产物增收、两次结籽、保种和分蘖，再按序号逐粒执行直属留种。杂草在发生时固定生长进度，退化种独立按原株身份确定，不进入普通留种系统。挖掘和空手收获共用结果。背包容不下所有分堆时，植株与背包都保持原状。

可运行示例见 [CropExtensionFixture](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropExtensionFixture.java)。[CropSystemsTest](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropSystemsTest.java) 验证了概率边界、遗传和旧存档，[BreedingFieldTest](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/BreedingFieldTest.java) 验证了满包、重载、掉落和复种。

## 存档与回退

[CropData](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropData.java) 按组件标识排序写入。编码须稳定且可逆，解码器负责校验业务取值。说明文字可以调整，持久标识和编码含义要保持稳定。

- 新种子使用第 3 版，田块使用第 4 版。历史种子按原版本编码，田块里每份品系独立携带版本。详见[格式表](crop-breeding.md#扩展与存档)。田块会检查当前植株、两株亲本和出生基准，即使子代没有继承，也会保留历史属性。
- 读取旧种子时不补写可选扩展。无法识别的标识、重复条目、损坏或不适用的值会中止读取。无法解析的种子不能播种，原物品保留。
- 首次启用会产生附加数据的扩展前，备份世界、玩家物品和插件数据。停用或变更扩展前保留原解码声明并迁移已有数据。回退到仅支持普通格式的插件时，需同时还原相应备份。
