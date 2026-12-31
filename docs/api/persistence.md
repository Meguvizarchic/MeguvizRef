# 持久化 schema 1.0

## 1. 存储内容与恢复原则

`StoredResolution` 保存强代码身份（`CodeIdentity`）、完整 `MemberDescriptor`、固定 `AccessPolicy` 以及修饰符约束。

- 查询 SHA-256 覆盖完整的精确查询条件、访问策略与修饰符要求；代码 SHA-256 覆盖有序的制品身份、加载配置与规则版本。这些哈希仅用于身份比对与损坏检测，不构成代码签名或安全授权。
- 仅 `exact_descriptor_hint` 支持恢复；`diagnostic_only` 记录不可进入执行路径。`FIRST` / `UNIQUE` / `ALL` 的覆盖结论不会在跨进程恢复时直接升级为完整证明。
- Provider 声明的 `complete` 只是提供方自述；`IndependentVerifier.verifyFiniteUniverse` 使用独立公开反射枚举对有限已知夹具核验完整候选集，用于发现遗漏。

## 2. 编解码容量与格式限制

编解码器在编码与解码两端对称限制单条记录最大 `64 KiB`、JSON 最大嵌套深度 16、最多 4096 个值节点（不计对象键名）、字符串最长 8192 字符以及最多 255 个参数。解码时严格要求 `\uXXXX` 为 ASCII 十六进制字符并拒绝孤立 UTF-16 代理项（合法代理对正常往返）；遇到重复键、非法 UTF-8、未知 major/minor 版本、额外未知字段、截断数据、浮点数或超限输入时一律拒绝。当前 minor 版本没有可忽略字段，因此未知 minor 也会被拒绝；未来扩展需同步更新 schema 合同与兼容夹具。

## 3. 文件存储与恢复条件

- `FileReceiptStore` 使用键的 SHA-256 作为文件名，键校验拒绝孤立 UTF-16 代理项以避免 UTF-8 替换碰撞；要求调用方独占存储目录并限制最大条目数（`1..10000`），拒绝符号链接与非常规文件，不负责跨多写入进程的容量协调；支持 `delete(key)`、`clear()` 与前置常规文件/容量校验的 `writeAll(Map)`（1.2.3 起；`MemoryReceiptStore.writeAll` 同样前置校验键值并在超容时按 LRU 淘汰）。
- `CompactFileReceiptStore`（1.2.3 新增）将全部收据打包保存在单个带魔数与末尾 SHA-256 校验的 `receipts.mvxr` 快照文件中（条目容量 `1..10000`，单文件上限 `32 MiB`），默认按 LRU 淘汰，条目数超过容量或快照超过单文件上限时都会移除最旧条目（亦可选严格拒绝模式，两种情况都抛出 `IOException`），调用 `writeAll(Map)` 时仅执行一次临时文件写入、`fsync` 与 `ATOMIC_MOVE`，适合 Android 冷启动批量持久化。目录必须由单个实例独占：每次写入都会以该实例的内存内容整体替换快照，多实例或多进程共用会互相覆盖。以更小容量重新打开时，LRU 模式淘汰最旧条目，严格模式抛出 `IOException`。
- 两个文件存储在打开时会清理崩溃遗留的临时文件。`FileReceiptStore.writeAll` 先校验全部记录与容量，但逐条落盘，中途 I/O 失败可能只写入部分记录；`CompactFileReceiptStore.writeAll` 整批原子替换。替换后不对目录执行 `fsync`，掉电时最近一次写入可能丢失。
- `ReceiptJson.explain(ResolutionReceipt)` 自 1.2.3 起同时输出 `interruption_origin` 字段（`UNKNOWN` / `SINGLE_FLIGHT_WAITER`）。它只用于诊断导出，不受第 2 节的单条记录上限约束（仍限制嵌套深度），大型 `ALL` 结果的输出可超过 `64 KiB`，不能交给 `ReceiptJson.decode` 或收据存储。`IndependentVerifier.verify` 优先走 `getDeclaredMethod` / `getDeclaredField` / `getDeclaredConstructor` 直查快路径，在协变返回、同名异型字段、缺参类或 `SecurityException` / `LinkageError` 时回退全表扫描，降低 `PersistentResolutions.restore` 冷启动开销且保持跨加载器与安全策略下的等价判定。
- 写入流程为：写临时文件 → 刷盘（`force`） → 检查线程中断标志 → 原子替换目标文件。无法执行原子替换时保留旧记录、清理临时文件（不掩盖主异常）并抛出 `IOException`。
- 恢复时必须传入与目标 `CodeScope` 一致的 `ClassLoader`（允许为 `null` 表示引导类加载器）及当前实际的强 `CodeIdentity`。`PersistentResolutions.restore` 在重新绑定阶段遇到作用域取消或关闭/代次过期时分别返回 `Status.CANCELLED` 与 `Status.STALE_IDENTITY`，并保留原始 `ResolutionResult`；读取文件途中线程被中断时也返回 `Status.CANCELLED`，中断标志保留。库会校验加载器与访问策略，代码集合变更与作用域 epoch 同步仍由外部加载系统负责。持久化文件不是安全边界，不能把不可信的哈希值宣称为已验证代码。

## 4. 恢复失败与批量写入边界

恢复失败时应结合 `status()`、`reason()` 和 `resolution()` 判断处理方式。读取存储阶段的失败不会产生解析结果。

| 情况 | 当前恢复状态 | 消费方处理 |
|---|---|---|
| 未找到记录 | `MISS` | 确认任务仍有效后按需查询 |
| 普通存储读取 `IOException` | `IO_FAILURE` | 原因记录异常类名，保留已有记录并按存储策略处理 |
| 调用前已中断、读取抛出 `InterruptedIOException` 或 `ClosedByInterruptException` | `CANCELLED` | 终止本次操作，保留已有中断标志，不自动重查或删除记录 |
| 存储读取或记录解码抛出 `IllegalArgumentException` | `INVALID_RECORD` | 先检查查询键和具体原因；该状态本身不能证明磁盘记录损坏 |

自定义存储仅抛出 `InterruptedIOException` 且没有设置线程中断标志时，恢复接口仍返回 `CANCELLED`，不会额外设置中断标志。消费方应检查返回状态。

| 存储实现 | `writeAll` 失败边界 |
|---|---|
| `ReceiptStore` 默认实现 | 按传入 Map 的迭代顺序逐条调用 `write`；异常直接向上传递，之前完成的写入没有统一回滚保证 |
| `MemoryReceiptStore` | 先校验并复制全部键值，校验失败保持已有记录 |
| `FileReceiptStore` | 先检查记录、目标文件及容量，实际逐条写入阶段失败可能留下已写入的前缀 |
| `CompactFileReceiptStore` | 整批准备新快照；严格容量检查失败时，内存记录与已有快照均保持不变 |

`CompactFileReceiptStore` 在 LRU 模式下以较小容量打开已有快照时，先在当前实例的内存中淘汰最旧条目。仅打开和读取不会将缩容结果写回快照；下次实际成功替换快照后才持久化。严格模式继续拒绝超出容量的已有快照。调用者仍需保证目录独占，不能让多个实例交替写入。

[返回文档目录](../README.md)
