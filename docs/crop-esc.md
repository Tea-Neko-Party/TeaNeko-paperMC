# 作物 ESC 接入指南

给现有作物加一个属性、一个基因位点或一条繁育规则，只需在扫描范围内贡献 [ICropFamily](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/ICropFamily.java)。仅提供规则时让 `species()` 返回空列表。新增物种及配套物品时，再按[物种与物品登记](crop-breeding.md#扩展与存档)接入。

本页描述 [MC-1.4.0](changelog/MC-1.4.0.md) 引入的作物 ESC 接口。[八种零阶与四种一阶](crop-breeding.md)共用[潜力、三项点数和特性](crop-breeding.md#看苗和留种)完成普通选育。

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
| 调整有种可收时多得一粒的概率或相邻架子缩时 | [CropSpecies](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/CropSpecies.java) 的 `bonusSeedPercent` 或 `pollenSeconds` | 有效品系 | 额外一粒概率用百分数表示，缩时用整数秒。分蘖与绒长由[收获结算](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropHarvest.java)和[接粉窗口](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/PollenWindow.java)读取，多株供粉取最大缩时。扩展避免再次计算同一特性。 |
| 调整异种杂交、回交机会 | `chanceSystems()` | 当前亲本和 `CropCross.Partner` 中的另一方、目标物种、亲本数、当前一侧 | 返回 `CropCross.Chances`。图鉴预测和实际抽取共用。 |
| 决定自然子代的附加属性和基因 | `inheritanceSystems()` | 子代初始快照和 `CropCross.Parents` 中实际抽中的两株亲本、亲本数及随机源 | 在目标物种的默认附加组件上继续计算。包括同种选育。 |
| 逐粒决定收获种子的附加属性 | `seedSystems()` | 原植株和 `ICropPlant.Seed` 中从零开始的序号及随机源 | 每粒先独立判普通新增特性，再由系统修改附加组件。相同品系合堆。 |

[CropSystems](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropSystems.java) 在 Spring 装配作物族时完成校验和编排。每条链中优先级大的系统先执行，同优先级按标识升序。系统接收固定的实体快照和上一步结果，叠加修改时从 `result` 继续。自然遗传和直属留种阶段仅修改附加组件，已经计算好的物种、潜力、时长、三项基础值和特性保持一致。

### 特性范围与旧种

[特性声明](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/NekoTraits.java)由 `ICropFamily.traits()` 提供。每个 `CropTrait` 定义一个稳定标识、所属池、最高等级、池内权重、单方入选百分数及各级的文案参数。定向特性另有每级加成百分数。**新增权重只管随机新增，单方入选率只管继承**。等级上限为 1、2 或 3。内置定义共 40 项，本批开放 19 项公共特性和十二种作物各自的专属特性。物种尚未登记的专属项不参与抽取和展示。

以下为 [NekoCrops](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/NekoCrops.java) 上的声明节选。扩展只需在所属的 Spring 作物族实现类补充自己的范围。

```java
@CropTraitScope(trait = "spring", include = "teaneko:cat_tail")
@CropTraitScope(trait = "affinity", tiers = 2)
@CropTraitConflict({"early", "late"})
```

- `@CropTraitScope` 可重复使用。公共项默认对全部物种开放，植物专属按 `include`，阶位项按 `tiers`。合并完所有声明后再处理 `exclude`。`@CropTraitTarget` 由目标物种所在的作物族提供，修改指定目标的机会，不授予目标该项特性。暂未注册的物种不能作为目标。 `CropBreeding.hasTraitTarget(id)` 只判断是否存在已登记的目标。共用说明写触发条件，田间提示只讲当前特性的效果。没有目标时使用外观和遗传说明。
- [CropTraitRegistry](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropTraitRegistry.java) 在装配期间校验范围、冲突、历史映射和重复标识。`CropBreeding.species(key)` 取回绑定后的物种，`traits().enabled()` 用于图鉴，`traits().effective(strain)` 提供计算快照。田间读写和图鉴均无需重新扫描注解。
- 既有扩展把原 `CropSpecies.Trait` 移至 `ICropFamily.traits()`，改用独立的 `CropTrait`。`CropSpecies.legacyTrait` 明确指定第一版特殊外观的映射。停用一项时保留定义和原有范围，另加排除声明。原始种袋、亲本记录和原样退回均保留其标识与等级，重新启用后可以恢复。新子代只占用有效项的槽位。`@CropTraitConflict` 的 `legacy = true` 只给存量合法的结实与瘪籽组合使用。

### 杂交与回交

内置物种由 `ICropFamily.usesHybridRules()` 接入[共享规则](breeding-rules.md)，按完整物种 ID 读取 `target` 和 `pollen`。独立 Java 扩展仍可用 `ICropFamily.lineages()` 提供 [CropLineage](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/CropLineage.java)。育出需求和成熟供粉分别校验，注册时取不可变快照。它们只用于服务端配对，不能写进种袋、田地、亲本记录、用户界面或客户端资源。原版首种由 `starter()` 表示，夜苔没有对应的原版材料，仍按零阶的固定时长校验。

[CropBreeding](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropBreeding.java) 在每次构建不可变规则快照时为声明了血统的物种编译路线，按无序亲本对索引、目标键排序。实际检测与面板预报使用同一代索引和公式。热加载成功时按代次使预测失效，进行中的检测仍用开始时的快照。可对照[配对回归样例](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropLineageTest.java)核对门槛、权重和未命中的路线。未声明血统的扩展仍可显式登记配对，也可参加同种繁育。

[CropCross](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/api/CropCross.java) 显式声明无序亲本对和一个目标。同一对可给出不同目标，重复目标或与自动路线冲突会让初始化失败。显式路线按声明顺序传入双方，自动路线按物种键降序确定方向，`partner.first()` 标明当前一侧。固定配对默认吻合度 100，默认基础率来自目标物种。正式 r2 公式下普通一至四阶为 15%、10%、6%、4%，双尾麦单独指定 20%。

[CropMutation](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropMutation.java) 在正式 r2 下只结算已登记、非零阶、不高于最高亲本一阶且吻合度超过 50 的目标。每个合格目标分别调用双方的概率系统。同一配对的多个目标须给出方向一致的回交比例。易变按双亲最高等级加成，只给最吻合的一组目标，同分均分加成。定向特性按目标单独计算。有组限时先在组内按每检概率分层分配。正式 r2 不设组限，合计机会最高 30%，按吻合度从高到低分配，同分依各自的机会按比例分。随后只给升阶目标应用亲本阶差补正，繁花最后乘 0.70，剩余机会回交。

`Chances(hybrid, first)` 先给出目标机会，再用 `first` 分配剩余机会。在没有其他修正、仅一个满吻合目标时，`new CropCross.Chances(0.20, 0.75)` 对应新品种 20%、第一亲本物种 60%、第二亲本物种 20%。没有合格目标或锁变时，`partner.target()` 为空，`hybrid` 必须为 0，仍可调整回交偏向。同种选育直接保留物种。

[CropSelection](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropSelection.java) 以当前选中的亲本对和目标物种为输入。起始潜力由 `CropPotential` 分配，三项各由 `CropVariation` 计算基准和补正，[CropInheritance](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropInheritance.java) 枚举最多四项的入槽分支，先消解互斥再分配两个槽。[`CropTraits`](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropTraits.java) 抽取等级并按新潜力结算一次突破变化。若增点或回落，直接命中和从特性分支转入都只抽一次[幅度](schema/old/traits/crop-breakthrough-points.md#连续函数)。增点随机选一项并按新上限截断，回落三项共用一次结果、逐项封底。出生记录的基准保留在补正前，植株按最终点数判草。新物种固定从 0 级开始。实抽和手册共用这些分布，附加位点的遗传系统仅在实际出苗时运行。

[CropForecast](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/genetics/CropForecast.java) 的 `perCheck()` 是每次检测直接得到该物种的机会，`chance()` 是已经出苗后该物种的占比。`levels()`、`breakthrough()` 和 `special()` 都以已经得到该物种为条件。汇总多对亲本时保留每对出苗率的权重。

[分级受损](schema/old/traits/crop-trait-loss.md)以入槽后的实际等级为准。实抽与预览共用按特性上限和传承下限合并后的等级分布。一次突破至多损失一项，受保护的项不参与抽签。只有最后一项有效植物专属整项脱落才扣减 `special()`。预览按各入槽分支、未保护项数和等级加权，降级不改变外观。

### 留种与重试

系统应是可重复的同步计算。物种效果和概率系统不抽随机数。出苗与留种使用上下文提供的随机源，不读取系统时钟或另建随机源。收获时使用由植株 UUID 派生的序列判产物增收、两次结籽、保种和分蘖，再按序号逐粒执行直属留种。杂草在发生时固定生长进度，退化种独立按原株身份确定，不进入普通留种系统。破坏田块时复用基础收成，只有正常田收才结算专属加成。背包容不下所有分堆时，植株与背包都保持原状。重试时不重抽基础收成，昼夜和邻株条件以本次收获现场为准。

可运行示例见 [CropExtensionFixture](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropExtensionFixture.java)。[CropSystemsTest](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/CropSystemsTest.java) 验证了概率边界、遗传和旧存档，[BreedingFieldTest](../src/test/java/org/zexnocs/teaneko/mc/feature/breeding/BreedingFieldTest.java) 验证了满包、重载、掉落和复种。

## 存档与回退

[CropData](../src/main/java/org/zexnocs/teaneko/mc/feature/breeding/CropData.java) 按组件标识排序写入。编码须稳定且可逆，解码器负责校验业务取值。说明文字可以调整，持久标识和编码含义要保持稳定。

- 新种子使用第 3 版，田块使用第 5 版。第 4 版田块的生长进度精确乘以 5，本轮时长保持不变，重新播种才应用新时长。历史种子按原版本编码，田块里每份品系独立携带版本。详见[格式表](crop-breeding.md#扩展与存档)。田块会检查当前植株、两株亲本和出生基准，即使子代没有继承，也会保留历史属性。
- 读取旧种子时不补写可选扩展。无法识别的标识、重复条目、损坏或不适用的值会中止读取。无法解析的种子不能播种，原物品保留。
- 首次启用会产生附加数据的扩展前，备份世界、玩家物品和插件数据。停用或变更扩展前保留原解码声明并迁移已有数据。回退到仅支持普通格式的插件时，需同时还原相应备份。
