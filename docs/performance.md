# 性能说明（1.2.0–1.2.3）

本页记录 1.2.0 两轮性能改动与 1.2.3 增量优化的依据、验证方法、主机测量结果和后续方向。

> **适用范围与验证说明**：除注明为真机的数据外，以下测量与并发校验数据均来自宿主 JDK 17 x86-64 环境，不代表 Android ART 上的收益。真机数据见[1.2.3 真机测量](#123-真机测量)，只来自一台设备，其他机型与系统版本需另行测量。

- 第 1 轮：计划调用无锁并发计数、作用域构造、结构查询成员表、描述符与缓存命中、`resolveRaw` / `isCurrent`。
- 第 2 轮：多线程共享作用域时的分段在途计数、jcstress 与变异检查、未命中路径（single-flight、覆盖范围字符串、精确描述符类型缓存）和桥接安装批量。

## 快路径选择

未注明版本的条目指 1.2.3。1.2.0 中只有 `QuerySpec.exact(MemberDescriptor)` 能不枚举成员表直接查找。

| 查询 | 是否枚举成员表 |
|---|---|
| `exact(MemberDescriptor)` | 否；返回/字段类型与直查结果不符时回退枚举 |
| `exactMethod` / `exactField`，或 `builder` 指定名称、参数（方法）和 `returns(...)`，层级为 `DECLARED` / `SUPERCLASSES` | 否；遇到协变返回、桥接方法或同名异型字段时回退 |
| `constructor` / `exactConstructor` | 否 |
| `Selection.FIRST` 加名称和参数（方法） | 否；直查到桥接方法或不满足其余条件的成员时回退 |
| `method(...)` / `field(...)`，不带返回/字段类型 | 命中时枚举，以确认唯一；成员不存在时不枚举 |
| `arguments(...)`、只给部分条件、`JAVA_PUBLIC` 下非 `FIRST` 的命中 | 是 |
| `Selection.ALL` 整表查询 | 是；同一作用域内再次读取时复用成员表 |

直查遇到 `LinkageError` 或 `SecurityException` 时也会回退，完整条件见[核心约定](api/core-contracts.md#3-缓存机制与容量限制)。

1. 能写出返回/字段类型就写上，这是避免枚举最简单的办法。
2. 同一批查询共用一个作用域；代码变化后推进 epoch 或重建作用域。每张表只读一次时，共用作用域没有可辨收益。
3. 绑定一次并保留计划。真机上单线程计划调用约 0.4 µs，同一查询的缓存命中约 0.05 µs，新作用域的一次精确查询约 4–5 µs（`View` 这样成员很多的类约 11 µs）。
4. 反复查询不存在的成员，或在同一作用域反复调用 `resolveRaw` 时，可分别开启 `Options.withNegativeCache(true)` 与 `withRawCache(true)`；两者默认关闭。
5. 基本类型字段用 `getInt` 等方法避免装箱，无参方法用 `call0` 避免参数数组。`call1` / `call2` 仍会分配参数数组，用途是避免 `null` 的可变参数歧义。

## 运行基准、jcstress 与变异检查

基准位于 `benchmark-jvm/`，只在显式开启时纳入构建，不发布，也不参与 `verifyHost`：

```sh
bash gradlew -Pmeguviz.benchmarks=true :benchmark-jvm:jmh \
  -Pjmh.include='InvokeBenchmark|ResolveBenchmark' \
  "-Pjmh.args=-f 2 -wi 3 -i 5 -w 1s -r 1s -prof gc"
```

结果写入 `benchmark-jvm/build/reports/jmh/results.json`。`-prof gc` 的 `gc.alloc.rate.norm` 即每次操作分配字节数（B/op），用法见 JMH 的 [Profilers 示例](https://github.com/openjdk/jmh/blob/master/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_35_Profilers.java)。

| 基准类 | 内容 |
|---|---|
| `InvokeBenchmark` | MethodPlan/FieldPlan/ConstructorPlan 与直接反射对比，含槽位号大于 127 的计划和 4 线程共享计划 |
| `ResolveBenchmark` | 作用域打开关闭；精确/结构查询的缓存命中（含 4 线程）与全新作用域未命中；155 个方法的 owner 上同一作用域内 8 个不同查询；桥接式 ALL 查询加逐个 `exportRaw` |
| `DescriptorBenchmark` | schema 快照、`MemberDescriptor.from`、描述符哈希、`summary()` 与桥接式查询构造 |
| `RawResolveBenchmark` | 桥接式 `resolveRaw` 导出，以及关闭原始结果缓存的整表首次枚举与共享作用域重复枚举 |
| `BatchResolveBenchmark`（第 2 轮） | 桥接安装批量：`java.lang.String` 上 1 或 20 个不同名的描述符目标，每个目标构造一次桥接默认结构查询；一个作用域内 `resolve`+`exportRaw` 或 `resolveRaw`、每个目标一个作用域，以及完整精确描述符 |

第 2 轮在 `InvokeBenchmark` 中增加了 2/8 线程共享计划、每线程独立作用域的 4 线程参照和"已出现过竞争的作用域上的单线程调用"，在 `ResolveBenchmark` 中增加了引用类型参数的精确未命中，在 `DescriptorBenchmark` 中增加了单个引用类型的解析。

### 类型缓存与声明表枚举：同机 A/B 对照

在 GitHub Actions 的 `CI` 工作流中手动开启 `ref_lookup_ab`，默认关闭。基线 A 固定为 `00d4f2bf15179d9cbce1a6e4b46b61aabbd0bdfc`，候选 B 为触发工作流的提交。两份源码分别检出，原实验同步候选的 `RawResolveBenchmark.java` 和 `ResolveBenchmark.java`；加入零参数实验后，工作流还同步 `DescriptorBenchmark.java`。运行前核对整个基准模块与构建输入。基线的 `ref-core` 生产源码保持原样。

同一 Linux runner、Temurin 17、JMH 1.37，执行顺序 A1、B1、B2、A2。每个负载每轮 3 个独立 JVM fork，单线程，每个 fork 预热 3 次、测量 5 次，每次 1 秒，启用 GC profiler。保留四份 JSON、版本与夹具摘要、两序对照表。7 个负载共 28 个结果格、420 次计时迭代。每个顺序分别汇报 A/B 耗时倍率和 B−A 的 B/op 差值。

| 负载 | 测量范围 |
|---|---|
| `wholeTableRawFreshScope` | 新作用域完整声明方法表，含作用域创建和关闭 |
| `wholeTableRawSharedScope` | 单线程在同一作用域重复枚举，已预热成员表和 schema，关闭原始结果缓存 |
| `exactReferenceWarmTypesRaw` | 重复解析含引用类型的精确描述符，关闭原始结果缓存；公开诊断不提供类型缓存命中次数 |
| `exactReferenceFreshTypesRaw` | 同一描述符在新作用域中解析，含创建和关闭 |
| `bridgeAllRawFreshScope` | 具名、单参数、三个匹配的结构查询及原始成员遍历 |
| `sessionEightQueriesRaw` | 一次作用域内执行八个不同的单匹配查询 |
| `rawScopeOpenClose` | 单独观测作用域生命周期成本，不从其他独立测量中直接扣减 |

判定口径在首次取数前固定：整表首次、重复枚举和重复引用类型解析为主要观察项；两序均降低耗时且均未增加分配时，记为同向改善。若仅分配下降，单列分配收益；两序耗时方向不一致时记为未决。任一负载两序均慢于基线超过 5% 时，列为需要调查的回退；其余负载也完整披露。该口径用于工程筛查，不把同一 fork 内的迭代当作独立实验，不宣称统计显著性。工作流验证数据完整性，通过工作流不代表性能判定自动通过。

首次枚举的计时包含作用域生命周期；重复枚举不代表跨线程共享。主机 JVM 数据不外推为 Android ART、应用启动或消费方端到端收益。

#### 2026-12-31 实测结果

[CI #52905752612](https://github.com/Meguvizarchic/MeguvizRef/actions/runs/52905752612)，候选 B 为 `02a7f5b8808ede2b2a4b3975940bd8fed14250e4`。Linux x86-64，AMD EPYC 9V45，Temurin 17.0.21.1+2。已核对两个提交、执行顺序、五份基准输入摘要及四份原始 JSON；28 个结果格、84 个 fork、420 次测量迭代均完整，重算的 14 行结果与远端报告一致。

下表各格按 A1/B1、A2/B2 分别记录。耗时单位为 ns/op，分配单位为 B/op。百分比按候选耗时相对基线计算，负值表示耗时降低。

| 负载 | A 耗时 | B 耗时 | 耗时变化 | A 分配 | B 分配 | 判定 |
|---|---:|---:|---:|---:|---:|---|
| `wholeTableRawFreshScope` | 16105.58 / 16340.47 | 14589.08 / 14438.04 | −9.42% / −11.64% | 49136.10 / 49136.10 | 43064.09 / 43064.09 | 同向改善 |
| `wholeTableRawSharedScope` | 4598.93 / 4730.13 | 3730.72 / 3543.50 | −18.88% / −25.09% | 12840.03 / 12848.03 | 6800.02 / 6800.02 | 同向改善 |
| `exactReferenceWarmTypesRaw` | 449.93 / 466.38 | 427.49 / 422.59 | −4.99% / −9.39% | 600.00 / 600.00 | 528.00 / 528.00 | 同向改善 |
| `exactReferenceFreshTypesRaw` | 1044.67 / 991.42 | 1025.58 / 1022.51 | −1.83% / +3.14% | 1584.01 / 1584.01 | 1576.01 / 1576.01 | 耗时未决 |
| `bridgeAllRawFreshScope` | 3034.93 / 3013.39 | 3019.63 / 3133.44 | −0.50% / +3.98% | 16904.02 / 16904.02 | 16656.02 / 16656.02 | 耗时未决 |
| `sessionEightQueriesRaw` | 6871.34 / 6922.50 | 6983.32 / 6714.37 | +1.63% / −3.01% | 20960.04 / 20960.04 | 20952.04 / 20914.71 | 耗时未决 |
| `rawScopeOpenClose` | 30.10 / 30.29 | 30.43 / 30.50 | +1.11% / +0.70% | 160.00 / 160.00 | 160.00 / 160.00 | 小幅变慢 |

三个主要观察项都满足预设的同向改善条件。首次整表枚举每次少分配约 6072 B（12.36%）；重复枚举少分配约 6040–6048 B（47.04%–47.07%）；重复引用类型解析少分配约 72 B（12%）。三重载查询两序均少分配约 248 B，但耗时方向不同。没有负载触发两序均慢于基线超过 5% 的调查条件。

首次和重复整表枚举的两个顺序中，候选三个 fork 的最大平均耗时均低于同序基线三个 fork 的最小平均耗时。重复引用类型解析的候选 fork 均值变异系数为 7.72% 和 7.40%，与观察到的耗时变化量级接近，且部分基线与候选的 fork 均值范围重叠。该项满足预设工程判据，分配下降较稳定，耗时仅有较弱的同向证据。八次不同查询的分配降幅也随轮次变化，不据此承诺稳定收益。两项优化在同一提交中验证，无法从这次对照精确分离各自的耗时贡献。

同一次 CI 的主机合同及消费者检查汇总为 268 项通过，核心合同输出 `TESTS=233 FAILURES=0`。36 组变异全部由合同失败捕获，无超时；其中跳过全局 LRU 命中刷新及取消公共成员表去重的变异均被对应新增用例捕获。jcstress 快速模式 48 项全部通过。Android API 27 与 37.2 模拟器分别通过 14 个测试组，Windows 主机验证通过。上述设备合同只验证行为，未测量本次优化的 ART 性能。

类型缓存和回执实验的两个固定基线早于 Central 开关及任务排序修正；零参数实验的固定基线已包含上述修正，早于 POM 行尾统一。工作流按完整基线提交分别核对原始根构建脚本的 SHA-256，再核对候选根脚本。确认两者身份后，将已复核的候选根脚本用于两份检出，记录基线原始摘要和共同使用的脚本摘要。未知基线或任一摘要不符时停止对照，须先审查构建差异。两个 `ref-core/src/main` 目录分别保留各自提交的生产源码，检查已跟踪差异和额外文件。主机对照不启用 Central 或 Android 构建。

### 描述符回执快照：增量对照判据

手动 CI 单独开启 `ref_receipt_ab`，以 `610c731334b8b4b8d50a7d3bf1da490e8bab2c3c` 为基线。与 `ref_lookup_ab` 互斥，沿用上面的七个负载、同机 A1/B1/B2/A2 顺序和采样参数。两轮类型缓存、成员表去重已包含在此基线内，不重复计入。

主要判据在取数前确定：首次与重复整表枚举两个负载，在两个顺序中均须每次至少少分配 512 B，且每序耗时增加均不超过 5%。其余五项作为对照，任一项两序均变慢超过 5% 或两序均增加超过 16 B/op 的分配时须调查，未查明前不接受改动。功能合同、ABI、变异检查和 Android 合同须通过。保留所有顺序与未达标项。

此次对照测量完整 `resolveRaw` 路径，不把结果解释为单独复制耗时、令牌路径收益、ART 或消费方端到端收益。

#### 2026-12-31 实测结果：未通过，撤回生产改动

[CI #52916689313](https://github.com/Meguvizarchic/MeguvizRef/actions/runs/52916689313)，候选为 `e67151aa633f4c400455433c2102706d34d43811`。Linux x86-64，AMD EPYC 7763，Temurin 17.0.21.1+2。五份基准输入摘要一致，四份原始 JSON 共 28 格、84 个独立 JVM fork、420 次计时和 420 次分配测量。重新计算的 14 行结果与远端报告一致。

下表保留两个执行顺序，耗时为 ns/op，分配变化为候选减基线的 B/op。百分比按原始未舍入数据计算。

| 负载 | 基线耗时 | 候选耗时 | 耗时变化 | 分配变化 | 判定 |
|---|---:|---:|---:|---:|---|
| `wholeTableRawFreshScope` | 30226.80 / 30199.10 | 29001.43 / 29643.49 | −4.054% / −1.840% | −640.01 / −640.00 | 满足 |
| `wholeTableRawSharedScope` | 5543.03 / 5591.71 | 6229.00 / 6016.32 | +12.375% / +7.594% | −640.00 / −640.00 | 未满足 |
| `rawScopeOpenClose` | 24.79 / 24.60 | 24.19 / 24.25 | −2.422% / −1.429% | 约 0 / 约 0 | 对照 |
| `bridgeAllRawFreshScope` | 4900.99 / 5051.32 | 4927.30 / 4971.47 | +0.537% / −1.581% | −32.00 / −32.00 | 耗时方向不一致 |
| `sessionEightQueriesRaw` | 12181.45 / 12105.23 | 12156.60 / 12075.64 | −0.204% / −0.245% | 约 0 / +37.33 | 单序分配增加 |
| `exactReferenceFreshTypesRaw` | 1836.99 / 1893.23 | 1783.27 / 1845.14 | −2.925% / −2.540% | 约 0 / 约 0 | 对照 |
| `exactReferenceWarmTypesRaw` | 731.20 / 740.22 | 705.58 / 730.20 | −3.504% / −1.353% | 约 0 / 约 0 | 对照 |

描述符投影视图减少了中间列表分配。两种整表负载均达到每次至少减少 512 B 的要求，但重复枚举两序耗时分别增加约 12.38% 和 7.59%，超过预设的 5% 上限。两个顺序中候选各 fork 的最低平均耗时均高于同序基线各 fork 的最高平均耗时。现有测量没有独立分离迭代器、索引访问、快照写入及编译优化的贡献，不对具体原因作确定性归因。

该次 CI 的七个任务均成功。Linux 与 Windows 主机分别记录核心合同 236 项、合同及消费者汇总 271 项；36 组变异出现明确合同失败，无超时和编译错误；jcstress 48/48，Android API 27 和 37.2 各 14 组通过。这些功能性结果未改变性能判定。

撤回 `CodeScope` 与 `ResolutionReceipt` 的本轮生产改动，保留新增的三项 JVM 回归合同及测量记录。生产源码恢复到 `610c731`，继续保留此前通过的类型缓存和成员表去重优化。本次实验的分配收益不计入最终版本。两次远端实验使用不同处理器，不能跨实验直接比较绝对耗时或相乘局部倍率。

### 零参数描述符：独立增量实验

手动开启 `ref_zero_ab`，与 `ref_lookup_ab`、`ref_receipt_ab` 互斥。基线固定为 `533e2d6783d4340672e06cd149e95cfd6369486b`。本实验只评估零参数成员描述符的构造成本，不计入此前的类型缓存、成员表去重或消费侧作用域复用收益。基线和候选使用完全相同的基准夹具，生产源码分别保留。沿用同机 A1/B1/B2/A2、JDK 17、JMH 1.37、3 个 fork、3 次预热、5 次测量及 GC profiler。

| 负载 | 测量边界 |
|---|---|
| `descriptorFromZero` | 已取得的零参方法构造描述符 |
| `descriptorFromZeroConstructor` | 已取得的零参构造器构造描述符 |
| `methodSchemaZero` | 零参方法的完整 schema 构造 |
| `descriptorFromOneString` | 一项引用类型参数的描述符，对照额外分支成本 |
| `methodSchemaThreeInts` | 三项原始类型参数的 schema，对照带参路径 |
| `wholeTableRawFreshScope` | 创建作用域、首次整表枚举和关闭 |
| `wholeTableRawFirstTwoReads` | 同一新作用域连续两次整表枚举及关闭，包含第二次建立 schema 的成本 |
| `wholeTableRawSharedScope` | 成员表和 schema 均已预热，关闭原始结果缓存 |

取数前固定判据。每个负载、每个顺序同时报告 JMH 总体均值，以及分别计算三个独立 fork 均值后取得的中位数。两个顺序分别验收，不合并结果。

1. 前两项为主负载，各自在两个顺序中均须满足以下任一条件：分配均值和 fork 中位数均至少减少 8 B/op；或耗时均值和 fork 中位数均至少降低 5%，且分配均值和 fork 中位数的增量均不超过 0.5 B/op。
2. 任一负载任一顺序的耗时均值增加超过 5% 时，不接受本轮候选。恰好增加 5% 不触发该拒绝条件。
3. `descriptorFromOneString` 或 `methodSchemaThreeInts` 任一带参对照在两个顺序中分配均值均增加超过 8 B/op 时，不接受本轮候选。
4. 门槛比较使用 JSON 原始十进制数值，百分比通过交叉相乘判断；汇总展示时才舍入。原始样本与 JMH 汇总分数的一致性校验单独保留相对误差容限，不用于放宽性能门槛。

上述规则在首次取数前经独立复审补充了十进制边界和耗时中位数要求，避免单个异常 fork 决定收益结论。完整披露两个顺序和未达标项。

功能检查须保持方法、构造器、字段描述符及签名、参数顺序、不可变性、原始成员引用身份和异常合同。连续两次枚举的结果是组合成本，不通过扣减独立基准推算第二次枚举的精确耗时。源码中的数组读取次数不等于运行时实际分配次数。主机数据不作为 Android ART 或 BIL 生产收益证明。

#### 2026-12-31 实测结果：通过，保留

[CI #52929859770](https://github.com/Meguvizarchic/MeguvizRef/actions/runs/52929859770)，候选为 `02aebda2c19c74db341e805b33e0df0748b0fda6`。七个任务全部成功。四份原始 JSON 共 32 个结果格、96 个独立 JVM fork、480 次耗时测量和 480 次分配测量。已独立核对七份基准与构建输入摘要，并复算两个顺序的总体均值、fork 中位数和性能判定。

下表按 A1/B1、A2/B2 顺序分别展示。耗时变化为候选相对基线的百分比，负值表示耗时减少；分配变化为候选减基线的 B/op。展示数值四舍五入，门槛使用原始数据判定。

| 负载 | 耗时均值变化 | 耗时 fork 中位数变化 | 分配均值变化 | 分配 fork 中位数变化 |
|---|---:|---:|---:|---:|
| `descriptorFromZero` | +1.522% / −1.962% | +3.812% / +0.026% | −16 / −16 | −16 / −16 |
| `descriptorFromZeroConstructor` | −2.465% / −5.816% | −2.583% / −2.503% | −16 / −16 | −16 / −16 |
| `methodSchemaZero` | −0.817% / −1.360% | +6.036% / −2.453% | −16 / −16 | −16 / −16 |
| `descriptorFromOneString` | +3.915% / −1.019% | +0.859% / −0.204% | 约 0 / 约 0 | 约 0 / 约 0 |
| `methodSchemaThreeInts` | −0.460% / −0.498% | −0.172% / −1.046% | 约 0 / 约 0 | 约 0 / 约 0 |
| `wholeTableRawFreshScope` | +1.376% / +3.397% | +1.213% / +4.172% | −608 / −608 | −608 / −608 |
| `wholeTableRawFirstTwoReads` | −3.948% / −0.824% | −3.753% / −1.811% | −1216 / −1216 | −1216 / −1216 |
| `wholeTableRawSharedScope` | −0.478% / +0.030% | −1.614% / +1.804% | −8 / −8 | 约 0 / 约 0 |

两个主负载两序的分配均值与 fork 中位数均减少约 16 B/op，超过 8 B/op 门槛。没有负载的单序耗时均值增加超过 5%，两个带参对照均未触发分配回退条件。候选通过预先声明的性能判据。

首次整表枚举两序耗时均小幅增加，分别为 1.38% 和 3.40%。零参 schema 第一序的耗时 fork 中位数增加 6.04%，该序总体均值降低 0.82%；两种统计量方向不同，完整保留。预热重复枚举的分配均值减少约 8 B/op，但 fork 中位数基本不变，不认定稳定分配收益。

夹具包含 155 个方法，其中 38 个零参方法。首次枚举减少约 608 B，连续两次枚举减少约 1216 B，分别与 38 × 16 B 和 2 × 38 × 16 B 的数量关系吻合。该关系仅适用于当前 JVM 与夹具，未验证其他运行时的对象布局和分配消除行为。

Linux 与 Windows 主机各通过 272 项合同及消费者检查；冻结 ABI 客户端另计 15 项。37/37 组变异均捕获，jcstress 48/48，API 27 和 37.2 模拟器各 15/15。两平台受控源码摘要与 143 份 Git 输入独立计算结果一致。

本轮保留零参描述符复用不可变空参数列表的实现。新增收益以降低分配为主，不承诺所有路径的耗时改善。尚未测量本轮候选的 Android ART 性能和 BIL 端到端收益。

### 成员描述符类名校验与规范化：独立增量实验

手动开启 `ref_owner_ab`，与其余三种性能实验互斥。固定基线 `e6336daed23ed7a12c01e6343eb0307ad3f54ffc`，已包含零参优化和 POM 行尾统一。候选在 `MemberDescriptor` 的类名校验中识别分隔符，并记录是否需要将 `/` 换成 `.`。每个输入仍完整校验，无共享缓存。点分类名省去一次替换前的查找，含斜杠输入沿用原替换逻辑。本实验同时调整分隔符分支，不能分别归因两项改动。`QuerySpec.Builder` 保持基线行为。

沿用 JDK 17、JMH 1.37、单线程 A1/B1/B2/A2，每臂每负载三个独立 fork，每个 fork 预热三次、测量五次，每次一秒，记录耗时与分配。七项构造负载分别为 `ownerDotted`（同一引用）、`ownerDistinct`（内容相同的三个不同实例）、`ownerRotating`（三个不同类名）、`ownerSlash`、`ownerShort`、`ownerUnicode` 和 `ownerLong`。字符串在计时前准备，轮换成本包含在对应负载内。三个整表负载沿用 `wholeTableRawFreshScope`、`wholeTableRawFirstTwoReads` 和 `wholeTableRawSharedScope`。新作用域不代表进程冷启动。

七项 `owner*` 负载均测量完整字段描述符的构造，使用测试状态中预先准备的字符串。`ownerDistinct` 的三个实例内容相同、引用不同；`ownerRotating` 的三个字符串内容互异。`ownerLong` 长度为 256 个 UTF-16 单元，`ownerUnicode` 覆盖基本多文种平面字符。补充平面的代理对及 4094 单元极限由功能合同检查。`wholeTableRawSharedScope` 已预热 schema，作为回退对照，不用于证明类名规范化的直接收益。工作流逐项核对预热和测量时长均为一秒。

首次取数前固定验收要求：

1. `wholeTableRawFreshScope` 为主要消费路径代理负载。两个顺序中，耗时均值和三个 fork 均值的中位数都须降低至少 5%。`ownerDotted` 在两个顺序中也须满足相同要求。
2. 全部十项负载在任一顺序的耗时均值增加超过 5% 即拒绝；分配均值或 fork 中位数增加超过 0.5 B/op 也拒绝。0.5 B/op 仅作为采样噪声容限，不接受新增对象分配。比较使用未舍入十进制数。
3. 必须通过原有功能与兼容性检查及新增 Unicode、长度、规范化、异常优先级合同。保留未通过的实验结果，不将主机测量外推为 ART、BIL 端到端或并发收益。

#### 2026-12-31 实测结果：未达到预设门槛

[CI #52935631834](https://github.com/Meguvizarchic/MeguvizRef/actions/runs/52935631834)，实验提交 `a1f23cc2678350c22207fcf48c554bd90544b827`。六个功能任务成功，性能任务按预设规则拒绝候选。四份原始 JSON 共 40 个结果格、120 个独立 JVM fork、600 次耗时测量和 600 次分配测量。已独立复核基线、候选、七份构建及基准输入摘要、测量参数和两个顺序的全部结果。

下表为候选相对基线的耗时变化，负值表示耗时降低。数值按 A1/B1 和 A2/B2 分别列出。

| 负载 | 耗时均值变化 | 耗时 fork 中位数变化 |
|---|---:|---:|
| `ownerDotted` | −27.893% / −28.694% | −28.914% / −28.745% |
| `ownerDistinct` | −27.938% / −27.623% | −28.464% / −28.246% |
| `ownerRotating` | −27.613% / −25.486% | −28.513% / −25.404% |
| `ownerSlash` | −7.656% / −6.924% | −8.045% / −6.833% |
| `ownerShort` | −12.736% / −14.190% | −12.836% / −14.865% |
| `ownerUnicode` | −23.542% / −24.589% | −23.299% / −24.016% |
| `ownerLong` | −33.202% / −33.508% | −35.125% / −35.374% |
| `wholeTableRawFreshScope` | −3.847% / −7.443% | −6.987% / −8.562% |
| `wholeTableRawFirstTwoReads` | −3.297% / −4.172% | −2.266% / −2.918% |
| `wholeTableRawSharedScope` | −1.165% / −0.664% | −1.967% / −0.198% |

十项负载的两个顺序均观察到耗时均值下降，没有负载触发耗时回退或分配增加上限。点分类名主负载通过。首次整表枚举第一序从 17528.439 ns/op 降至 16854.139 ns/op，降幅 3.847%，未达到必须降低至少 5% 的预设条件；第二序从 17077.906 ns/op 降至 15806.820 ns/op，降幅 7.443%。第一序 fork 中位数达到条件，但不能替代总体均值要求。

首次整表和连续两次枚举的分配变化均小于 0.01 B/op。共享作用域重复枚举第一序的分配均值减少约 8 B/op，中位数基本不变，第二序基本不变，不认定稳定收益。构造负载的分配变化基本为零。

Linux 和 Windows 主机分别通过 272 项，旧 ABI 客户端另计 15 项。变异检查 37/37、jcstress 48/48、API 27 和 37.2 模拟器各 15/15。功能通过不改变性能判定。

本轮候选不予采用，保留新增 Unicode、长度、引用身份和异常顺序回归测试，以及独立对照夹具和失败结果。上述实验收益不计入当前保留方案。此前通过的零参数优化继续保留。未测量本实验的 ART、真实消费端、并发或进程冷启动收益。

### 双参与三参描述符：独立分配实验

手动开启 `ref_compact_ab`，与其余四种性能实验互斥。基线固定为 `efbfd6ab23811701be130639033047aae72993ea`，已包含默认配置收束和字段、存储故障恢复合同。实验只修改 `MemberDescriptor` 的内部参数存储与校验遍历方式，不新增公开 API，不改变缓存策略或默认容量。

双参与三参分别使用私有固定字段列表，继续通过 `Collections.unmodifiableList` 提供不可修改视图。零参和单参沿用既有实现，四参及以上沿用原有列表存储。构造器使用索引检查 void 参数。这两项内部改动作为一个候选共同验收，不分别归因。

按压缩指针、8 字节对齐的主机对象布局估算，在保留标准包装的情况下，双参和三参列表各可能减少约 24 B。原有 `WideTarget` 的 39 个双参、37 个三参方法全部使用重复 int 参数；按该模型，首次完整枚举可能少分配约 1824 B，连续两次约 3648 B。该估算不包括迭代器消除、JIT 优化或运行时布局差异，不代表实测结果，也不代表生产参数分布。

新增独立混合夹具，包含引用、原始类型、数组和多维数组；五个方法的参数数量为 2、2、3、4、8。历史 `WideTarget` 保持不变。混合整表检查覆盖成员数量、检查数量、完整性、回执顺序和五个手写签名。混合字符串工厂使用预先构造的参数数组。比较、签名及 Map 命中使用预建对象；首次哈希包含新建描述符的成本。

同机 JDK 17、JMH 1.37，单线程 A1/B1/B2/A2，每臂每负载三个独立 fork，每个 fork 三次预热及五次测量，每次一秒，启用 GC profiler。19 项负载共 76 个结果格、228 个 fork、1140 次耗时和 1140 次分配测量。性能任务超时预算为 55 分钟。

#### 取数前固定判据

以下分配下限按基线减候选计算，单位 B/op。每个执行顺序分别要求总体均值和三个独立 fork 均值的中位数同时满足。

| 负载 | 最少减少 B/op |
|---|---:|
| `descriptorFromMixedPair`、`descriptorFromMixedTriple` | 各 20 |
| `descriptorCreateMixedTriple` | 20 |
| `methodSchemaMixedTriple`、`methodSchemaThreeInts` | 各 20 |
| `wholeTableRawFreshScope` | 1500 |
| `wholeTableRawFirstTwoReads` | 3000 |
| `wholeTableMixedFreshScope` | 60 |

1. 任意负载、任一执行顺序的耗时均值增加超过 5%，或分配均值、分配 fork 中位数任一增加超过 0.5 B/op，拒绝候选。
2. `descriptorMixedEquals`、`descriptorMixedLastMismatch`、`descriptorMixedMapHit`、`descriptorMixedSignature`、`descriptorMixedFirstHash` 五项消费负载额外要求耗时 fork 中位数增加不超过 5%。
3. 其余对照为 `descriptorFromZero`、`descriptorFromZeroConstructor`、`methodSchemaZero`、`descriptorFromOneString`、`descriptorFromMixedFour`、`wholeTableRawSharedScope`。共享作用域已经建立 schema，不预设分配收益。
4. 全部比较沿用原始十进制数与独立 fork 统计。运行环境、输入、样本矩阵或完整性校验失败均不能作为通过证据。不得删样、合并两个顺序或用历史结果替代本轮数据。
5. 功能验收要求主机合同、独立消费者、冻结 ABI、变异、并发和两个 Android 模拟器合同通过。检查参数顺序、签名、异常优先级、相等与哈希一致性、数组副本及不可修改视图，包括迭代器、子列表和无效果的修改操作。

只有满足全部条件才保留本轮生产改动。分配下降单独报告，不据此推算耗时、Android ART、BIL 端到端或三库整体倍率。

#### 实测结果：拒绝，撤回生产改动

[CI #52944617689](https://github.com/Meguvizarchic/MeguvizRef/actions/runs/52944617689)，实验提交 `eef88cf6d704e798834c3d75d4deac4d7791821b`。Linux x86-64、AMD EPYC 7763、Temurin 17.0.21.1+2。六个功能任务成功，性能任务完成全部测量后按预设判据拒绝候选。独立复算核对了七份基准及构建输入摘要、四份原始 JSON、76 个结果格、228 个独立 JVM fork、1140 次耗时与 1140 次分配测量，以及远端两张各 38 行的结果表。

下表按 A1/B1、A2/B2 分别列出，耗时变化为候选相对基线的百分比，分配变化为候选减基线的 B/op。判定使用未舍入的十进制数。

| 负载 | 耗时均值变化 % | 分配均值变化 B/op |
|---|---:|---:|
| `descriptorFromZero` | -0.916 / +0.509 | 约 0 / 约 0 |
| `descriptorFromZeroConstructor` | -3.128 / -8.833 | 约 0 / 约 0 |
| `methodSchemaZero` | +2.298 / +2.546 | 约 0 / 约 0 |
| `descriptorFromOneString` | +4.870 / -6.829 | 约 0 / 约 0 |
| `descriptorFromMixedFour` | +1.460 / +0.228 | 约 0 / 约 0 |
| `descriptorFromMixedPair` | -1.159 / -5.248 | -24.000 / -24.000 |
| `descriptorFromMixedTriple` | -7.146 / -4.049 | -24.000 / -24.000 |
| `descriptorCreateMixedTriple` | -2.222 / -13.755 | -24.000 / -24.000 |
| `methodSchemaThreeInts` | -3.588 / +0.128 | -24.000 / -24.000 |
| `methodSchemaMixedTriple` | -13.649 / -8.775 | -24.000 / -24.000 |
| `descriptorMixedEquals` | -49.603 / -49.611 | -32.000 / -32.000 |
| `descriptorMixedLastMismatch` | -45.161 / -43.789 | -32.000 / -32.000 |
| `descriptorMixedMapHit` | -36.450 / -36.008 | -32.000 / -32.000 |
| `descriptorMixedSignature` | -11.502 / -11.983 | 约 0 / 约 0 |
| `descriptorMixedFirstHash` | -4.569 / +0.413 | -24.000 / -24.000 |
| `wholeTableRawFreshScope` | +5.959 / +2.906 | -6151.989 / -6151.995 |
| `wholeTableRawFirstTwoReads` | +6.031 / +3.115 | -12303.977 / -12303.988 |
| `wholeTableRawSharedScope` | -0.276 / +1.750 | -8.000 / +0.001 |
| `wholeTableMixedFreshScope` | +18.587 / +16.502 | -71.999 / -71.999 |

八项指定分配下限在两个顺序的均值与 fork 中位数上均满足。首次整表和连续两次整表的第一序耗时均值超过 5% 上限，对应 fork 中位数分别增加 3.598% 和 3.173%。混合整表两个顺序的耗时均值均超过上限，fork 中位数分别增加 17.287% 和 21.069%，且每序候选最快的 fork 均慢于同序基线最慢的 fork。四项均按取数前固定的均值门槛拒绝，未改变统计口径。

双参与三参描述符的单次分配下降约 24 B。首次整表实际减少约 6152 B，超过 76 个双三参方法按固定字段模型估算的 1824 B。连续两次的节省接近首次的两倍。测量没有分别隔离列表表示、校验遍历、迭代器及编译优化的贡献，额外分配下降的原因未确定。共享作用域第一序的约 8 B 降幅来自一个 fork，第二序没有复现。

实验提交在 Linux 和 Windows 各通过 282 项主机合同及消费者检查，冻结 ABI 另计 15 项；变异检查 37/37、jcstress 48/48、API 27 和 37.2 模拟器各 15/15。两平台 JVM 制品摘要 8/8 一致。以上功能结果属于实验提交，回退后及后续新增并发合同需另行验收。

撤回本轮 `MemberDescriptor` 生产改动，保留原有零参数优化、混合夹具、不可修改视图回归测试和失败记录。本轮局部收益不计入保留方案；未测量 Android ART 或真实消费端的端到端收益。

### jcstress

`stress-jvm/` 是可选的 [jcstress](https://github.com/openjdk/jcstress) 0.16 模块（Maven Central 上的最新版本），同样只在显式开启时纳入构建，不参与 `verifyHost`；CI 以独立任务运行下面的快速模式：

```sh
# 约 1.5 分钟：单一 JVM 配置、不拆分各 actor 的编译模式
bash gradlew -Pmeguviz.jcstress=true :stress-jvm:jcstress "-Pjcstress.args=-m quick -jvmArgs -Xmx1g -sc false"
# 完整组合（多种 JVM 参数与编译模式，8 vCPU 上超过 40 分钟）
bash gradlew -Pmeguviz.jcstress=true :stress-jvm:jcstress "-Pjcstress.args=-m quick"
```

报告写入 `stress-jvm/build/reports/jcstress/index.html`。

| 测试 | 内容 | 禁止的结果 |
|---|---|---|
| `AdmissionStress.CloseWhileCallingBase` / `CloseWhileCallingCells` | 两个调用者与 close 竞争，分别在单字和已分段的作用域上 | Provider 未关闭或关闭多次、在目标执行时关闭、由被拒绝的调用者关闭、关闭后仍有目标进入、拒绝消息不同 |
| `AdmissionStress.ConcurrentClosers` | 两个 close 与一个调用者竞争 | 同上 |
| `AdmissionStress.NoAdmissionAfterRejection` | 调用者 1 被拒绝后发布标志，调用者 2 先读标志再调用 | 读到拒绝标志之后仍被接受 |
| `AdmissionStress.ResolveAndCallWhileClosingCells` | 已分段作用域上解析（基础字）、计划调用（单元）与 close 三方竞争 | Provider 关闭次数/时机错误、关闭后仍有进入或拒绝消息异常 |
| `AdmissionStress.InflateWhileCallingAndClosing` | 基础字触发分段膨胀的同时与计划调用、close 竞争 | 同上 |
| `MemoStress.HitVersusClose` / `HitVersusEpoch` | 最近项视图命中与 close、`advanceCodeEpoch` 竞争 | close 返回后仍得到缓存结果；epoch 推进返回后仍得到旧 epoch 令牌 |
| `MemoStress.MemoStaysLruTail` | 容量 2 时一个线程命中、另一个线程写入并淘汰 | 视图非空却不是 LRU 尾部 |

### 变异检查

默认合同模式要求每个变体的测试总数与未修改的对照组一致。jcstress 模式按变体选择不同的测试集合，分别核对各自的计划数与完成数；存在 soft errs 或 hard errs 时判为无效结果。

`tools/mutation_check.py` 把 ref-core 源码复制到 `build/mutation/<变体>/`，逐个应用一个"看起来合理但错误"的实现变体，再运行合同测试（默认）或 jcstress（`--jcstress`，需先执行 `bash gradlew -Pmeguviz.jcstress=true :stress-jvm:jcstressClasspath`）。未改动的对照必须通过，每个变体都必须有明确的测试失败证据。超时、编译失败、报告缺失、计数不一致或无测试失败记录的进程异常均不能计为捕获。`skip-final-resolver-clear` 还要求对应的末次排空清理合同失败。历史测量按当时的脚本记录，未据新规则重新运行的结果不作追认。

```sh
python3 tools/mutation_check.py
python3 tools/mutation_check.py --jcstress --only cells-before-base,cell-skips-base-check,increment-then-check
```

结果见下文"第 2 轮验证"。

## 第 1 轮改动与依据

### 计划调用：无锁在途计数

1.0.0 的每次计划调用进入两次作用域监视器（进入和释放），并用 `HashMap<Long, Slot>` 查槽位，槽位号超过 127 时每次调用都装箱。JDK 15 起偏向锁默认关闭（[JEP 374](https://openjdk.org/jeps/374)），无竞争的监视器也需要原子操作；多线程共享同一作用域时监视器竞争使单次调用升到约 1 µs。

现在调用路径不进入监视器：

1. 令牌对一个 volatile 绑定快照校验 identity、epoch、按下标寻址的槽位和描述符（先比较引用，同一槽位的令牌共享描述符实例）。
2. 在途计数与关闭标志放在同一个原子整数里：只有关闭位未置位时才 CAS 计数加一。
3. `close` 在锁内用一次 `getAndAdd` 置位关闭位，这是唯一的线性化点。此前已进入的调用计入排空；之后的调用看到关闭位直接拒绝，不修改计数。

没有采用"先自增再检查"：被拒绝的调用方可能成为最后一个释放者，从而在别的线程里执行 Provider 关闭，并让 `close()` 在没有真实在途工作时也不同步关闭 Provider。压力测试能捕获这种实现以及"非原子读取计数"的实现。该推理依赖 volatile 与原子操作的全局同步顺序（[JLS §17.4.4](https://docs.oracle.com/javase/specs/jls/se17/html/jls-17.html#jls-17.4.4)）。也测过把计数放到单独缓存行：4 线程结果差异在误差内（264±77 对 249±60 ns/op），因此未采用，避免每个作用域多分配约 150 字节。

### 作用域构造

`UUID.randomUUID()` 每次都经过共享的 `SecureRandom`（见 [JDK 17 UUID 源码](https://github.com/openjdk/jdk17u/blob/master/src/java.base/share/classes/java/util/UUID.java)）。identity 改为"每次类加载一个随机前缀 + 递增序号"，仍是 UUID 文本格式，进程内唯一。identity 从来不是安全凭证：`ResolvedMember` 有公开构造器，代码注释也说明令牌不是能力凭证。`ReflectionResolver` 与 `QueryCoordinator` 改为首次未命中时创建。

### 结构查询：作用域内成员表

HotSpot 的 `getDeclaredMethods()` 每次返回全部 Method 的新副本（[JDK 17 `Class.copyMethods`](https://github.com/openjdk/jdk17u/blob/master/src/java.base/share/classes/java/lang/Class.java)）；ART 的 `getDeclaredMethodsUnchecked` 每次按隐藏 API 规则过滤并分配新的 Method 镜像（[AOSP java_lang_Class.cc](https://android.googlesource.com/platform/art/+/refs/heads/main/runtime/native/java_lang_Class.cc)）。同一作用域内对同一 owner 的多次结构查询因此重复复制整张表。

- `ReflectionResolver` 按 (Class 身份, 成员种类, public/declared) 缓存结构查询的成员表，保持首次枚举顺序，`FIRST` 不变。
- 按表 LRU 淘汰，保留的 Member 引用总数不超过作用域容量（空表计 1）；超过容量的单表只用一次。
- 枚举抛出 `LinkageError`/`SecurityException` 时不缓存，下次重新枚举。
- epoch 推进与 close 时清空。
- Provider 候选域与 `ProviderCoverageVerifier` 继续直接枚举，保持独立复核。

Spring 的 `ReflectionUtils` 也缓存 `getDeclaredMethods()` 结果以避免新建 Method 实例（[源码](https://github.com/spring-projects/spring-framework/blob/main/spring-core/src/main/java/org/springframework/util/ReflectionUtils.java)），但它是进程级软引用缓存。这里限定在作用域内，以保留 close/epoch 释放 loader 的合同。代价：首次枚举之后才生效的隐藏 API 豁免或类结构变化不会反映到已缓存的表，调用方应推进 epoch 或换作用域，这与"代码变化后推进 epoch"的既有约定一致。

`DECLARED` 与 `SUPERCLASSES` 各自只枚举一次每个声明类的成员表。`Member` 相等要求声明类相同，同一 class 文件也不能声明同名同描述符的两个方法或字段（[JVMS §4.5、§4.6](https://docs.oracle.com/javase/specs/jvms/se17/html/jvms-4.html#jvms-4.6)）。因此这两种结构查询省去匹配结果的防御性集合，构造器同样适用。父子类遮蔽的字段、覆写方法及返回类型不同的协变桥接方法仍分别保留。

`JAVA_PUBLIC` 继续对 `getMethods()`/`getFields()` 的匹配结果按 `Member` 防御性去重，保持首次出现的顺序，不依赖不同运行时对多接口继承的展平细节。第二个匹配与首项直接比较，已有两个不同匹配后才按需建立集合。Provider 候选去重与独立覆盖复核保持原有逻辑。候选预算、中断检查仍逐成员执行，`candidateChecks` 在本地累加、结束时发布一次。集合分配与耗时的实际变化需通过同环境基准测量。

### 描述符与查询

- `TypeDescriptor.of` 原位校验，不再 substring；`MemberDescriptor.from` 与 `MethodSchema` 每个类型只校验一次。合同测试以 1.0.0 实现的逐字副本为 oracle 做差分。
- `MemberDescriptor.hashCode()` 与 `QuerySpec.summary()` 惰性记忆。

### 缓存命中

查询缓存仍是锁内 access-order LRU。新增一个 volatile 的"最近使用项"视图：由锁内命中设置，写入新项和 clear/epoch/close 时清空，所以非空时必为 LRU 尾部，直接返回不改变淘汰顺序。线程已中断时走原锁路径。

### 面向桥接的 API

- `resolveRaw(QuerySpec)`：与 `resolve` 相同的状态和回执，直接返回原始成员，不创建 binding，长会话不会因导出累计触发 `binding_capacity`。
- `isCurrent(loader, identity, epoch)`：一次加锁完成三项检查。

## 第 2 轮改动与依据

### 多线程计划调用：按竞争分段的在途计数

第 1 轮之后，每次计划调用仍对作用域的同一个原子整数做一次 CAS 加一和一次减一。多个线程共享一个作用域时，这个缓存行在核心之间来回迁移：基线在 1/2/4/8 线程下为 16.7/96/237/618 ns/op，而每个线程各用一个作用域时 4 线程约 21 ns/op。

做法参考 `java.util.concurrent.atomic.Striped64`（`LongAdder` 的基础）：没有竞争时只更新一个基础字，CAS 失败才视为竞争并创建一组带填充的计数单元，按线程散列到单元（[JDK 17 源码](https://github.com/openjdk/jdk17u/blob/master/src/java.base/share/classes/java/util/concurrent/atomic/Striped64.java)，其注释说明数组中的原子量容易共享缓存行，所以单元需要填充）。在途计数还要求“关闭后拒绝、排空后恰好关闭一次 Provider”，因此在 Striped64 之上增加了关闭顺序和排空交接：

1. 基础字：低 30 位是在途数，第 30 位是 INFLATED，符号位是 CLOSING。无竞争的计划调用读一次基础字，在两个标志位都未置位时 CAS 加一；释放时减一并检查符号位，与第 1 轮的原子操作次数相同。
2. 分段：某次调用在基础字上的 CAS 连续失败两次后，在作用域锁内创建单元表，然后给基础字置 INFLATED。表长是不小于处理器数的 2 的幂（2 至 64），单元相隔 8 个独立的 `AtomicInteger`（按顺序分配时约 128 字节，即 HotSpot `@Contended` 的默认填充宽度 [`ContendedPaddingWidth`](https://github.com/openjdk/jdk17u/blob/master/src/hotspot/share/runtime/globals.hpp)），首尾各留一段填充，8 核上约 1.6 KB。1.2.3 之前用的是 `AtomicIntegerArray`；在一台 Android 13 真机上，调用方尚未被 JIT 编译时，4 线程共享计划的每次调用约 10 µs，改为 `AtomicInteger` 数组后为 1.6–2.1 µs（具体原因未查明），准入与关闭协议不变。每个作用域最多创建一次，此后不再加锁。读到 INFLATED 且 CLOSING 未置位的调用按 `Thread.getId()` 选单元并 CAS 加一，冲突时探测下一个单元；解析仍在锁内计入基础字。
3. 关闭顺序：close 在锁内先对基础字、再依次对每个单元执行 `getAndAdd(CLOSING)`。单元上的调用以“刚读到的基础字未关闭”作为入口条件。若调用 A 被拒绝，A 一定已经看到某个字的 CLOSING，而基础字最先置位，所以在 A 被拒绝之后才开始的调用 B 读基础字时一定看到 CLOSING。因此不会出现“一个调用被拒绝之后另一个调用仍被接受”，与单字时“close 的一次置位是线性化点”等价；单元 CAS 落在基础字关闭之后的调用，线性化在它读基础字的时刻。依据是 volatile 与原子操作的全局同步顺序（[JLS §17.4.4](https://docs.oracle.com/javase/specs/jls/se17/html/jls-17.html#jls-17.4.4)）。C-SNZI 的叶子到达也按“看到根仍开放的时刻”线性化，见下文。
4. 排空交接：close 在置位前写入交接计数，初值为字数加一（基础字、全部单元和 close 自己），放在单元表前部的填充里，不增加作用域对象的大小。置位时计数为零的字由 close 代为交还份额；计数不为零的字，由其最后一个释放者（减一后看到“CLOSING 且计数为零”的那次）交还一份；close 最后交还自己的一份。交还总数恰好等于初值，取得最后一份的一方关闭 Provider：若在途工作在 close 的锁内阶段已全部结束，就是 close 本身，否则是最后释放的在途调用。被拒绝的调用方不修改任何计数或份额，因此不会执行 Provider 关闭。没有单元时仍是第 1 轮的单字协议。
5. 不变的部分：拒绝消息、epoch 语义、`diagnostics()` 的键；`inFlight` 是各字之和，静止时精确，并发变化时与 `LongAdder.sum()` 一样不一定对应某一时刻。`scopeOpenClose` 的分配仍是 376 B/op（新增的 `cells` 引用落在原有的对象对齐空隙里）。

这与 BRAVO（[Dice & Kogan, USENIX ATC 2019](https://www.usenix.org/conference/atc19/presentation/dice)）一类“读者只写自己散列到的槽位，写者扫描整张表”的读者指示器相似；不同之处是 close 不等待在途调用结束，而是用份额把关闭交给最后一个离开者。

### 为什么不用 SNZI

SNZI（[Ellen, Lev, Luchangco, Moir, PODC 2007](https://dl.acm.org/doi/10.1145/1281100.1281106)）只回答“是否有剩余到达”，它的可关闭变体 C-SNZI（[Lev, Luchangco, Olszewski, SPAA 2009](https://people.csail.mit.edu/mareko/spaa09-scalablerwlocks.pdf)）在关闭后让到达失败、让最后一次离开得知已清空，关闭只修改根节点，语义上正好对应在途计数控制。但在它的树中，叶子计数从 0 变为 1 时要先到达父节点，叶子回到 0 时也要离开父节点。计划调用只持续十几纳秒，每个线程散列到的叶子几乎总在 0 和 1 之间往返，于是几乎每次调用都会更新根，竞争又集中到一个字上。SNZI 适合到达者在同一叶子上长时间重叠的场景（例如读写锁的读者），这里改用各线程独立计数、由 close 一次性扫描的分段方案。

### 第 2 轮验证

合同测试新增的并发计数与关闭用例：

- 只在竞争时分段：单线程 2 万次调用和 200 次开关作用域都不创建单元；4 线程竞争后创建一次，之后不再替换，单元个数与间隔符合上文。
- 排空顺序：分段后 3 个调用阻塞在单元、1 个 Provider 解析阻塞在基础字，close 后分别以“单元先排空”和“基础字最后排空”两种顺序释放，Provider 只在最后一个结束后关闭一次。
- 竞态压力：自然竞争 100 轮、强制分段 150 轮，每轮 4 个工作线程与 close 竞争，检查在途时关闭、由被拒绝调用方关闭、close 返回后仍被接收、另一调用被拒绝后仍被接收、关闭后仍有目标进入以及关闭次数。并发 close 100 轮。
- 中间状态：把分段作用域的基础字置为关闭而单元仍开放（close 第一步之后的状态），此时任何线程的调用都必须被拒绝；另有观察线程在 close 期间反复读取，确认不存在"某个单元已关闭而基础字仍开放"的时刻。
- 其他：single-flight 只在出现等待者时创建 future；成员表视图跟随 LRU 尾部并随清空丢弃；最近项视图在写入后不再服务旧尾部；覆盖范围字符串不变；精确描述符类型缓存的加载器隔离、无负缓存、容量上限与丢弃。

变异检查结果（主机 JDK 17，`tools/mutation_check.py`；"合同"列是失败的合同用例数，jcstress 列是 `-m quick -jvmArgs -Xmx1g -sc false` 下失败的配置数）：

| 变体 | 说明 | 合同测试 | jcstress |
|---|---|---|---|
| `close-skips-cells` | close 只给基础字置 CLOSING，把所有单元当作空闲 | 6 项失败 | 32/40 配置失败 |
| `cells-before-base` | close 先关单元、后关基础字 | 1 | 1/40 |
| `cell-skips-base-check` | 分段后的调用不检查基础字的 CLOSING | 1 | 1/40 |
| `no-close-share` | 交接计数漏掉 close 自己的一份 | 4 | 28/40 |
| `pending-after-closing` | 置位之后才写交接计数 | 3 | 23/40 |
| `increment-then-check` | 单元先加一、发现关闭再撤销 | 1 | 8/40 |
| `release-to-base` | 所有释放都减基础字 | 9 | 32/40 |
| `inflate-without-lock` | 不加锁、不检查状态就创建单元 | 2 | 9/48（单独复测） |
| `inflated-before-cells` | 先置 INFLATED 再发布单元表 | 4 | 未稳定复现 |
| `release-exact-closing` | 释放只在恰好等于 CLOSING 时排空，忽略 INFLATED 位 | 2 | 8/40 |
| `idle-shortcut-always` | close 总把交接当作自己完成 | 3 | 24/40 |
| `memo-survives-put` / `-close` / `-epoch` | 写入、close、epoch 推进后保留最近项视图 | 各 1 | 各 4/12 |
| `table-memo-stale-after-hit` / `table-memo-survives-clear` | 成员表视图不跟随命中、clear 后保留 | 各 1 | 未运行 |
| `type-cache-ignores-loader` / `-negative` / `-unbounded` / `-survives-clear` | 类型缓存只按名字做键、记住失败、不受容量限制、clear 后保留 | 2 / 1 / 1 / 1 | 未运行 |

未改动的对照在两种检查下都通过。20 个变体全部被合同测试发现；jcstress（`-m quick -jvmArgs -Xmx1g -sc false`）另外独立发现其中 13 个并发变体，`inflated-before-cells` 只能由合同测试中按顺序构造的中间状态用例稳定发现。

jcstress 结果（当前实现）：9 个测试、60 个配置全部通过，没有失败、软错误或硬错误（`-m quick -jvmArgs -Xmx1g -sc false`，约 1.5 分钟）。每个测试的样本数在 210 万至 550 万之间；`CloseWhileCallingCells` 观察到全部 4 种允许的结果，`MemoStaysLruTail` 的 210 万个样本全部为"视图即尾部"。

### single-flight：只在出现等待者时创建 future

每次未命中都会在协调器中登记一个 flight。以前每个 flight 都带一个 `CompletableFuture`，拥有者完成后再移除。现在第一个等待者在协调器监视器内创建 future；拥有者在同一监视器内先完成 future、再移除 flight，已挂上的等待者得到同一结果或同一异常，之后的调用者开始新的 flight。没有等待者的未命中不再分配和完成 future。合同测试覆盖成功、异常和"无等待者时不分配"三种情况。

### 安装批量：同一作用域多次结构查询

MeguvizHook 桥接计划用一个作用域解析同一 owner 上的多个描述符目标。对 `BatchResolveBenchmark` 用 JFR 采样（`-prof jfr`）后，每次查询除了不可避免的成员筛选、schema 与回执外，还有几项可以去掉的开销：

- 成员表查找：每次查询都分配 `TableKey` 并在锁内查 `LinkedHashMap`。现在保留最近使用的表（即 LRU 尾部）的无锁视图，同一 owner 的连续查询直接使用；与第 1 轮的缓存命中视图一样，视图非空时必为尾部，不改变淘汰顺序。视图随表的 `clear` 丢弃，不需要淘汰时也不再创建 values 迭代器。
- 覆盖范围字符串 `"java-visible:" + owner + ":" + hierarchy`：在连续相同的 owner 与 hierarchy 之间复用（不可变对象的竞态单检查），字符串内容不变。
- owner 校验：`QuerySpec.Builder` 和 `MemberDescriptor` 以前拼出 `"L" + owner.replace('.', '/') + ";"` 再交给 `TypeDescriptor.of` 校验，现在原位检查同样的条件并给出同样的消息；合同测试对 1.0.0 实现的副本做了 2 万条随机字符串的差分。桥接式查询构造从 360 降到 184 B/op。

### 测量过但未采用

- 多元素回执与结果的列表复制：`ResolutionReceipt` 和 `ResolutionResult` 的公开构造器会防御性复制列表。内部免复制的构造路径需要新增公开 API（这些类与 `CodeScope` 不在同一个包），改用 `List.copyOf` 又会改变 null 元素的处理且需要 Android API 30，因此多元素时保留复制。1.2.3 只在构造器内部省去 0 或 1 个元素时的临时列表，不涉及 API，空值检查不变。
- 整表查询始终跳过 schema：真机上首次整表读取快约 3.6%，但共享作用域重复读取同一张表慢一倍（约 0.196 ms 升到 0.394 ms），因此未采用。1.2.3 改为只在首次读取时跳过，第二次读到同一张表再建立 schema，重复读取的耗时不变，数据见[对比已发布的 1.2.0](#对比已发布的-120)。
- 作用域内 `Class` 到类型描述符的记忆：1.2.0 时未做。1.2.3 改为在 `TypeDescriptor` 内按类名复用最近的描述符（进程内 256 槽，碰撞时覆盖）；它只保存字符串，不持有 `Class` 或加载器，因此不影响类卸载。
- 缓存每次未命中的 `Context` 快照：会让作用域对象跨过 8 字节对齐边界，`scopeOpenClose` 每次多分配 8 B，与"不加重作用域开关"的要求冲突。

### 精确描述符类型缓存：加载器身份审查

精确描述符查询每次未命中都对 owner 调用 `Class.forName(owner, false, 作用域 loader)`，并对每个引用类型的参数和返回/字段类型调用 `Class.forName(name, false, L)`。Provider 候选复核和遮蔽声明类的精确复核走同一路径。实现缓存之前，先对照[核心约定](api/core-contracts.md)核对加载器身份：

1. 约定：owner 经作用域 loader 加载；类型优先用 owner 的定义加载器 L 解析，使类型身份与实际声明一致；读取 L 或用 L 解析被安全管理器拒绝时回退到作用域 loader，再用反射得到的实际 `Class` 校验；不初始化；没有负缓存。
2. 键：（发起加载器的引用身份，名字）。先按加载器身份选子表，再按名字查找，所以一个加载器永远拿不到经另一个加载器查到的 `Class`；回退路径以作用域 loader 为键，和定义加载器的条目分开。owner 的二进制名不能含 `;` 或 `[`，类型条目用描述符字符串（`L...;`、`[...`），两类名字不会相同。
3. 命中等价于重新调用：HotSpot 在 `loadClass` 返回由其他加载器定义的类后，把 L 记为该类的发起加载器（JDK 17 [`SystemDictionary::load_instance_class`](https://github.com/openjdk/jdk17u/blob/master/src/hotspot/share/classfile/systemDictionary.cpp) 中的 `update_dictionary`），之后同一 L 的查找先命中 L 的字典；ART 的 [`ClassLinker::FindClass`](https://android.googlesource.com/platform/art/+/refs/heads/main/runtime/class_linker.cc) 先查 L 的类表，`loadClass` 成功后把结果插入 L 的类表，竞态时返回先记录的类。JVMS [§5.3](https://docs.oracle.com/javase/specs/jvms/se17/html/jvms-5.html#jvms-5.3) 规定 JVM 记录发起加载器。因此缓存首次成功的结果，与之后对同一 L 再次调用得到同一个类。
4. 只缓存成功：`ClassNotFoundException`、`LinkageError` 和 `SecurityException` 都不进缓存，下次重新查找。
5. 生命周期与上限：缓存属于 resolver，随 epoch 推进和 close 丢弃，与成员表和 schema 缓存相同；条目数不超过作用域容量。打开期间强持有这些 `Class`，因而也延长其定义加载器的生命周期，直到 epoch 推进或 close。
6. 安全管理器：命中时不再执行 `Class.forName` 内部的权限检查，同一（加载器，名字）的决定只在首次查找时评估。SecurityManager 自 JDK 17 起弃用并计划移除（[JEP 411](https://openjdk.org/jeps/411)），Android 没有它；每次查询仍调用 `getClassLoader()` 并执行其权限检查，回退行为不变。`LoaderSecurityContractTest` 的四项用例照常通过。
7. 不增加单次解析的成本：resolver 的第一次查找不使用缓存、不分配缓存结构，同一作用域出现第二次查找后才开始缓存。

结论：可以做，键必须包含发起加载器身份。合同测试用一个子优先加载器构造"两个 owner 的定义加载器不同、参数类型同名但身份不同"的场景，在同一作用域内交替查询，并检查无负缓存、容量上限和随 epoch/close 丢弃；变异检查确认"只按名字做键"和"不受容量约束"两种变体会失败。

## MethodHandle / LambdaMetafactory 调研（未采用）

- JDK 18 起核心反射本身改用 method handle 实现（[JEP 416](https://openjdk.org/jeps/416)）。JDK 17 的 `Method.invoke` 前若干次走本地实现，之后生成字节码访问器。下表中直接 `Method.invoke` 约 3.8 ns，计划调用剩余开销主要来自在途计数与状态校验，不在反射调用本身。
- 语义不同。`MethodHandle.invokeWithArguments` 原样抛出目标异常，不包装为 `InvocationTargetException`；类型不符时抛 `ClassCastException` 或 `WrongMethodTypeException`，而不是 `IllegalArgumentException`（[Android MethodHandle 文档](https://developer.android.com/reference/java/lang/invoke/MethodHandle)）。访问检查发生在查找时而不是每次调用，调用者敏感方法看到的调用者也不同。
- Android 上 `MethodHandle.invoke`/`invokeExact` 需要 minSdk 26；lambda 由 D8/R8 在构建期脱糖（[Java 8 支持说明](https://developer.android.com/studio/write/java8-support)），运行时不能依赖 `LambdaMetafactory`。

结论：默认路径保持 core reflection。将来若提供可选的 method handle 计划，必须另起名称，并用差分测试覆盖异常、转换和访问矩阵。

## 测量结果

环境：OpenJDK 17.0.2（64-Bit Server VM 17.0.2+8-86），Intel Xeon Platinum 8488C，8 vCPU 共享沙箱；JMH 1.37，`-f 2 -wi 3 -i 5 -w 1s -r 1s -prof gc`。

- 优化前：提交 `fb9d258` 的库源码（即 d8cc690）加同一套基准源码。
- 优化后：提交 `58dc759`。
- `±` 为 JMH 给出的 99.9% 置信区间。

`bridgeAll*` 三行在完整运行中受宿主负载干扰（误差约 ±1–3 µs），表中是单独重跑的结果。

| 基准 | 线程 | 优化前 ns/op | 优化后 ns/op | 优化前 B/op | 优化后 B/op |
|---|---|---|---|---|---|
| `InvokeBenchmark.directInvoke`（参考） | 1 | 3.82 ± 0.11 | 3.80 ± 0.09 | 0 | 0 |
| `InvokeBenchmark.planInvoke` | 1 | 38.7 ± 0.29 | 16.7 ± 0.21 | 0 | 0 |
| `InvokeBenchmark.planInvokeHighSlot` | 1 | 40.7 ± 3.69 | 16.9 ± 0.45 | 24 | 0 |
| `InvokeBenchmark.planFieldGet` | 1 | 38.7 ± 0.28 | 16.7 ± 0.98 | 0 | 0 |
| `InvokeBenchmark.planNewInstance` | 1 | 40.1 ± 2.39 | 18.8 ± 1.93 | 56 | 56 |
| `InvokeBenchmark.directInvokeThreads4`（参考） | 4 | 98.9 ± 347.5 | 6.78 ± 1.46 | 0 | 0 |
| `InvokeBenchmark.planInvokeThreads4` | 4 | 995.1 ± 226.9 | 229.3 ± 58.9 | 0 | 0 |
| `ResolveBenchmark.scopeOpenClose` | 1 | 293.2 ± 49.6 | 67.3 ± 0.49 | 752 | 376 |
| `ResolveBenchmark.exactHit` | 1 | 20.3 ± 1.70 | 9.31 ± 0.19 | 0 | 0 |
| `ResolveBenchmark.exactHitThreads4` | 4 | 477.4 ± 101.3 | 9.72 ± 0.47 | 0 | 0 |
| `ResolveBenchmark.structuralHit` | 1 | 19.8 ± 1.24 | 9.02 ± 0.06 | 0 | 0 |
| `ResolveBenchmark.exactMissFreshScope` | 1 | 1380.3 ± 115.5 | 869.0 ± 13.2 | 2728 | 2064 |
| `ResolveBenchmark.structuralMissFreshScope` | 1 | 6683.4 ± 105.9 | 4115.6 ± 50.5 | 24856 | 17000 |
| `ResolveBenchmark.inheritedMissFreshScope` | 1 | 7588.6 ± 1405.0 | 4082.1 ± 24.5 | 26040 | 18256 |
| `ResolveBenchmark.bridgeAllMissFreshScope` | 1 | 10037.2 ± 3061.3 | 4865.1 ± 126.1 | 28048 | 19144 |
| `ResolveBenchmark.bridgeAllExportFreshScope` | 1 | 8321.0 ± 164.5 | 4968.4 ± 88.7 | 28088 | 19176 |
| `RawResolveBenchmark.bridgeAllRawFreshScope` | 1 | - | 4652.9 ± 52.3 | - | 18576 |
| `ResolveBenchmark.structuralEightQueriesOneScope` | 1 | 53232.2 ± 2028.4 | 10882.0 ± 159.4 | 189203 | 27080 |
| `ResolveBenchmark.sessionEightQueriesExport` | 1 | 53278.9 ± 2956.6 | 11298.9 ± 122.4 | 189399 | 27592 |
| `RawResolveBenchmark.sessionEightQueriesRaw` | 1 | - | 10700.3 ± 270.9 | - | 25848 |
| `DescriptorBenchmark.methodSchemaOneString` | 1 | 396.4 ± 142.3 | 207.5 ± 9.38 | 1248 | 640 |
| `DescriptorBenchmark.methodSchemaThreeInts` | 1 | 319.1 ± 88.7 | 147.1 ± 21.4 | 872 | 392 |
| `DescriptorBenchmark.descriptorFromOneString` | 1 | 316.8 ± 6.77 | 211.9 ± 9.58 | 1216 | 584 |
| `DescriptorBenchmark.descriptorHashCode` | 1 | 18.1 ± 0.14 | 0.49 ± 0.02 | 40 | 0 |
| `DescriptorBenchmark.querySummary` | 1 | 52.1 ± 1.65 | 0.57 ± 0.01 | 192 | 0 |
| `DescriptorBenchmark.bridgeQueryBuild` | 1 | 171.4 ± 11.0 | 118.5 ± 9.49 | 640 | 360 |

解读：

- 4 线程共享同一计划时仍约 230 ns/op，开销来自所有线程更新同一个在途计数。直接 `Method.invoke` 没有共享写。
- 全新作用域的结构查询主要花在一次 `getDeclaredMethods()` 复制上（155 个方法约 17 KB）。成员表缓存只在同一作用域内复用，因此"每次解析新开作用域"的模式只受益于构造、描述符和 visited 的改动。
- `querySummary` 与 `descriptorHashCode` 的数字是同一实例重复调用的记忆效果；新建查询的首次调用仍需计算一次。

### 第 2 轮测量

环境同上。优化前为 main `8340a3c`（第 1 轮合入后）的 ref-core，优化后为第 2 轮合入提交 `6f3d5a7`；两者使用同一套基准类，只替换 ref-core 构件，按 base、head、head、base 交替运行两轮（每侧每轮一个 fork，`-wi 3 -i 5 -w 1s -r 1s -prof gc`），表中为两轮全部测量迭代的中位数。运行期间主机负载约 1.6–2.5（8 vCPU）。

| 基准 | 线程 | 优化前 ns/op | 优化后 ns/op | 优化前 B/op | 优化后 B/op |
|---|---|---|---|---|---|
| `InvokeBenchmark.planInvoke` | 1 | 18.6 | 18.5 | 0 | 0 |
| `InvokeBenchmark.planInvokeAfterContention`（已分段的作用域，单线程） | 1 | 18.4 | 18.3 | 0 | 0 |
| `InvokeBenchmark.planInvokeThreads2` | 2 | 106.1 | 19.1 | 0 | 0 |
| `InvokeBenchmark.planInvokeThreads4` | 4 | 228.4 | 19.4 | 0 | 0 |
| `InvokeBenchmark.planInvokeThreads8` | 8 | 725.0 | 28.9 | 0 | 0 |
| `InvokeBenchmark.planInvokeThreads4OwnScope`（参考：每线程一个作用域） | 4 | 19.7 | 19.4 | 0 | 0 |
| `ResolveBenchmark.scopeOpenClose` | 1 | 74.6 | 75.1 | 376 | 376 |
| `ResolveBenchmark.exactHitThreads8` | 8 | 13.2 | 13.2 | 0 | 0 |
| `ResolveBenchmark.exactMissFreshScope` | 1 | 1012.5 | 1009.0 | 2064 | 1944 |
| `ResolveBenchmark.structuralMissFreshScope` | 1 | 4527.6 | 4423.8 | 17000 | 16712 |
| `ResolveBenchmark.structuralEightQueriesOneScope` | 1 | 12377.9 | 11905.2 | 27080 | 24440 |
| `BatchResolveBenchmark.exactOneScopeRaw`（20 个目标） | 1 | 23833.7 | 16663.5 | 35352 | 29760 |
| `BatchResolveBenchmark.structuralOneScopeRaw`（20 个目标） | 1 | 25669.9 | 23270.6 | 50864 | 42272 |
| `BatchResolveBenchmark.structuralOneScopeExport`（20 个目标） | 1 | 27183.5 | 24432.3 | 55107 | 46512 |
| `BatchResolveBenchmark.structuralScopePerQueryExport`（20 个目标，每个一个作用域） | 1 | 87261.2 | 81211.8 | 325014 | 317333 |
| `DescriptorBenchmark.bridgeQueryBuild` | 1 | 123.5 | 114.7 | 360 | 184 |

解读：

- 上表采集于分段单元仍为 `AtomicIntegerArray` 时；1.2.3 改为 `AtomicInteger` 数组后，`planInvokeAfterContention` 与各 `planInvokeThreads*` 的数字未在同一环境重测，只能说明分段本身的效果。
- 多线程共享一个作用域的计划调用从随线程数线性上升变为基本持平：8 线程 725 → 28.9 ns/op（8 vCPU 为 4 核 × 2 SMT），与"每线程一个作用域"的参照相当。单线程调用和作用域开关没有变化。
- 同一作用域解析 20 个目标时，结构查询快约 10%，完整精确描述符快约 30%（类型缓存省去重复的 `Class.forName`）。每个目标一个作用域时成员表无法复用，主要成本仍是每次的 `getDeclaredMethods()` 复制，这正是桥接应在同一次安装中共用一个作用域的原因。
- 后续收束优化中，`CodeScope` 的 `cache` 与 `memberSlots` 改为按需懒分配，并在 `1.2.3` 中加入精确签名直查快路径（`ReflectionResolver.directStructural`）、8 槽无锁热点查询表（`recentTable`）、可选负/原始结果缓存、`loaded` 真 LRU 淘汰以及 `FieldPlan` 原始类型零装箱 / `MethodPlan.call0` 零数组调用。

### 1.2.3 新增路径测量

环境：Windows 宿主，Microsoft OpenJDK 17.0.21.1 x86-64，JMH 1.37，`-f 3 -wi 3 -i 5 -w 1s -r 1s -prof gc`；`alternatingFourHits` 为 `-f 12 -wi 2 -i 2 -w 500ms -r 500ms`。表中为全部测量迭代的中位数，主机与前两轮不同，不能跨表比较。

| 基准 | 线程 | 1.2.3 ns/op | 1.2.3 B/op | 说明 |
|---|---|---|---|---|
| `ResolveBenchmark.structuralMissFreshScope`（155 方法参照） | 1 | 4356 | 16624 | 无返回类型的 `UNIQUE` 需枚举声明表 |
| `ResolveBenchmark.directExactMethodMissFreshScope` | 1 | 1025 | 2000 | `QuerySpec.exactMethod` 直查快路径；与上一行查找同一方法，但多给出了返回类型，因此差距反映两种写法，不是同一查询的前后对比 |
| `ResolveBenchmark.alternatingFourHits`（4 组不同查询交替） | 1 | 36.5 | 0 | 写时复制 8 槽无锁 `recentTable`，每次操作含 4 次命中，单次约 9.1 ns；12 个进程的范围为 32.7–40.0 ns |
| `ResolveBenchmark.negativeCacheHit` | 1 | 8.17 | 0 | `Options.withNegativeCache(true)` 无锁命中 |
| `ResolveBenchmark.rawCacheHit` | 1 | 18.5 | 0 | `Options.withRawCache(true)` 命中已准备成员 |
| `ResolveBenchmark.scopeOpenClose` | 1 | 72.2 | 288 | 懒分配低于 1.2.0 的 376 B/op |
| `InvokeBenchmark.planFieldGetInt` | 1 | 15.9 | 0 | 原始 `int` 字段零装箱读取 |
| `InvokeBenchmark.planCall0` | 1 | 16.5 | 0 | 零参调用零 `Object[]` 分配 |

热点表按查询哈希选起始槽，槽位被占时顺延到下一个空槽。查询哈希包含 `Class` 的身份哈希，每个进程都不同；若碰撞时直接覆盖，约四成进程会反复复制整张表，`alternatingFourHits` 升到 90–142 ns、160 B/op。交替查询超过 8 个时仍会互相覆盖，并回到锁内缓存。

1.2.3 下 `stress-jvm` 的 9 项 jcstress 测试（`-m quick -jvmArgs -Xmx1g -sc false`）在 CI 的 4 核 Linux 主机上展开为 48 个配置，全部通过；配置数随主机而变。`tools/mutation_check.py` 扩展至 34 项变异，全部击杀。

### 1.2.3 真机测量

环境：Xiaomi 2210132C，Android 13（API 33），arm64；`samples/android-consumer` 的 release APK（经 R8）。优化前为提交 `c96c3b1`（1.2.3 开发中的版本，不是已发布的 1.2.0），优化后为本节写入时的库源码，两者使用同一套基准源码。每侧各构建两份代码布局不同的 APK 轮换运行：`speed` 用 `cmd package compile -m speed` 预编译，8 轮；`default` 为安装后的默认状态，6 轮。单元格为两份 APK 各自的“每轮中位数的中位数”，单位 ns/op。

| 场景 | `speed` 优化前 | `speed` 优化后 | `default` 优化前 | `default` 优化后 |
|---|---|---|---|---|
| 直接 `Method.invoke`（参考） | 237 / 228 | 242 / 239 | 254 / 272 | 259 / 270 |
| 计划调用，单线程 | 391 / 391 | 394 / 390 | 428 / 413 | 419 / 428 |
| 计划调用，4 线程共享 | 2264 / 2313 | 430 / 438 | 2516 / 2392 | 467 / 484 |
| 共享作用域重复精确查询（缓存命中） | 51 / 52 | 51 / 52 | 57 / 52 | 56 / 56 |
| 新作用域精确描述符查询 | 6973 / 6839 | 4969 / 5028 | 6910 / 6928 | 5474 / 4842 |
| 新作用域 `exactMethod` + `resolveRaw` | 6118 / 5876 | 3704 / 3962 | 6250 / 6204 | 3800 / 3939 |
| `View` 精确查找，直接 `getDeclaredMethod`（参考） | 4797 / 4798 | 4810 / 4771 | 5093 / 5053 | 5049 / 5059 |
| `View` 精确查找，新作用域 | 13271 / 13172 | 11503 / 11030 | 14576 / 14222 | 11362 / 11725 |
| `View` 精确查找，共享作用域 | 10921 / 11045 | 10236 / 10022 | 11358 / 11278 | 10366 / 10291 |
| `View` 整类枚举，直接 `getDeclaredMethods`（参考） | 4797109 / 4798050 | 4794630 / 4794573 | 4799031 / 4795771 | 4802021 / 4802333 |
| `View` 整类枚举，新作用域 | 5645948 / 5641760 | 5415401 / 5416958 | 5644841 / 5642787 | 5412310 / 5420031 |
| `View` 整类枚举，共享作用域 | 215935 / 215042 | 195227 / 196755 | 215614 / 215539 | 197151 / 196708 |

每次操作的分配量（B/op，两种模式的中位数相同，另有说明的除外）：

| 场景 | 优化前 | 优化后 |
|---|---|---|
| 新作用域精确描述符查询 | 2949 | 1966（`speed` 下为 1802 / 1638） |
| 新作用域 `exactMethod` + `resolveRaw` | 2621 | 1311 |
| `View` 精确查找，新作用域 | 3932 | 2294 |
| `View` 精确查找，共享作用域 | 2294 | 1638 |
| `View` 整类枚举，新作用域 | 308019 | 212992 |
| `View` 整类枚举，共享作用域 | 58982 | 49152 |

- 分配量按每个样本的总分配计算，计数粒度约 16 KB，因此小数值只是近似值。单线程计划调用与缓存命中低于该粒度，记为 0；4 线程场景不统计分配。
- 单线程计划调用没有可辨差异，各份 APK 的范围互相重叠。
- 缓存命中在稳态下持平（预热 100 万次）。只预热 2000 次时结果不稳定，两次各 8 轮的 `speed` 复测中优化后慢约 12%–30%（优化前 144–162 ns，优化后 182–187 ns）。两版命中路径的主要方法预编译出的指令除地址外相同。后来改为从第一次调用起连续记录 4 万次，两种模式、两种场景顺序各 6 轮，没有重现这一差距：优化后与优化前的配对比值中位数为 0.97–0.99，但单对比值在 0.68–1.39 之间，说明预热期的结果主要随场景顺序、代码布局和轮次变化，不宜用来比较版本。
- 首次加载类并查询时，只计查询慢约 3%，连同 `CodeScope.open` 一起计则快约 2%–3%，范围有重叠：作用域身份串改为首次使用时创建，这部分开销从 `open` 移到了首次查询。
- 新作用域的整类枚举约九成时间花在系统的 `getDeclaredMethods` 上，库内优化对总耗时影响有限；同一个类要多次查询时，应共用一个作用域。
- 以上两表测于“首次整表读取跳过 schema”之前，该优化的结果见下一小节。

#### 对比已发布的 1.2.0

设备与方法同上，各 6 轮；1.2.0 取自 Maven Central 的源码包。`table-pass` 模拟 BIL `KavaMemberLookup` 的整表读取：一次操作依次读取 `Button`、`Activity` 两条继承链和几个小类的方法表与字段表，每张表只读一次。单位 ns/op。

| 场景 | `speed` 1.2.0 | `speed` 1.2.3 | `default` 1.2.0 | `default` 1.2.3 |
|---|---|---|---|---|
| 整表读取，直接反射（参考） | 12488268 / 12489284 | 12473008 / 12483503 | 12494518 / 12495078 | 12482057 / 12491081 |
| 整表读取，每张表新建作用域 | 15174987 / 15164349 | 13985026 / 14035677 | 15156016 / 15163828 | 14060768 / 14052058 |
| 整表读取，整批共用作用域 | 15196081 / 15179193 | 13979818 / 14002969 | 15179401 / 15181394 | 14000651 / 14007487 |
| `View` 整类枚举，新作用域 | 5579961 / 5587253 | 5235831 / 5236227 | 5584810 / 5585208 | 5234096 / 5234211 |
| `View` 整类枚举，共享作用域 | 224339 / 221659 | 199232 / 195159 | 221156 / 221688 | 200734 / 197938 |
| 新作用域精确方法 + `resolveRaw` | 7559 / 7598 | 3689 / 3731 | 7451 / 7800 | 3906 / 3914 |

- 1.2.0 与 1.2.3 两列来自先后两次轮测；两次都包含同一份加入“首次整表读取跳过 schema”之前的 1.2.3 APK，其整表读取结果相差不到 0.4%。
- 与该 APK 同轮对比，跳过 schema 使首次整表读取再快约 3.5%–4%，分配再降约 27%，共享作用域重复枚举持平。同轮中新作用域精确描述符查询在 `speed` 下持平，在 `default` 下慢约 3%–12%，而该查询不执行改动过的方法。
- 为此按两种代码布局各配对复测 12 次。`default` 下预热 2000 次时，每一对都是跳过 schema 的版本更慢，中位数约 8%；预热 10 万次后差距消失（两种布局为 +1.4% 与 -1.7%）。这与 JIT 编译时机不同相符，但没有直接记录编译事件。`speed` 下预热 10 万次时，一种布局慢约 6%（12 对中 10 对），另一种慢约 2%（12 对中 6 对），不能排除布局带来的小幅差异。与 `c96c3b1` 相比，预热 10 万次后该查询在两种模式下都快约 32%–35%。
- 最后一行 1.2.0 没有 `exactMethod(Class, ...)`，用条件相同的 `builder` 查询代替。
- 整表读取总耗时降约 7.5%，每次操作的分配由约 1.26 MB 降到 0.54 MB（每张表新建作用域）。扣除直接反射后，库自身的开销由约 2.7 ms 降到约 1.6 ms。
- 直接反射占了整表读取的大部分时间：即使库的开销为零，相对 1.2.0 也只能快约 1.22 倍。
- 每张表只读一次时，共用作用域与逐表新建作用域没有可辨差异；共用作用域的收益来自重复查询同一个类。

## 后续方向

1. 在更多 ART 真机与系统版本上运行 `BenchmarkInstrumentation`；目前只有一台 Android 13 设备的性能数据。API 27 与 37.2 已由 CI 模拟器验证功能契约，但模拟器耗时不能代表真机。
2. 消费方（如 BIL `KavaMemberLookup` 与 `hook-ref-bridge`）升级至 `1.2.3` 后，可评估以 `QuerySpec.exactMethod`/`exactField`/`exactConstructor` 与 `Selection.FIRST` 替代外层旁路直查。依赖“优先非桥接方法”的调用点须加 `bridge(false)`，未找到时再发起一次不带该条件的查询，见[核心约定](api/core-contracts.md)。`negativeCache` 与 `rawCache` 只对反复使用同一作用域的场景有意义。
3. 多元素回执与结果的内部免复制构造需要跨包 API，若将来调整包结构可再评估。
4. jcstress 目前只在 x86 主机上运行；如有 ARM 主机，补跑一次完整组合。

[返回文档目录](README.md)
