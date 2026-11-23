# xrpc 设计规格（Design Spec）

**版本**：V1.0
**日期**：2026-11-23
**状态**：已评审定稿（方案 B）

---

## 1. 背景与定位

- **定位**：团队内部通用 RPC 框架，供多个团队接入。要求 API 兼容性承诺、文档、扩展点稳定性。
- **参考**：《类 Dubbo RPC 框架功能清单与实施规划》（仓库根目录），按其 Phase 1-3 路径实施。
- **技术底座**：Java 21 + Netty 4.1 + Spring Boot 3.x（仅 starter 层）、Nacos 注册与配置中心。
- **非目标**：gRPC/Triple 互通、服务网格 Sidecar、泛化调用（Phase 4 视需要再评估）。

## 2. 关键决策（ADR 摘要）

| # | 决策 | 结论 | 核心理由 |
|---|------|------|----------|
| D1 | 内核形态 | **方案 B：权威内核 + 五个模块化开口**（弃全微内核） | 方向成本不对称：权威→开放是增量变更，微内核→收紧是破坏性变更；内部框架选型收敛，微内核复杂度预付无收益 |
| D2 | 注册中心 | Nacos | 注册+配置二合一，Phase 2 动态配置直接复用；运维轻、接入成本低 |
| D3 | SPI 机制 | JDK ServiceLoader + `@SPI` 注解自研简版 ExtensionLoader（约百行），不用 Dubbo 式 IOC/AOP/字节码生成 | 五点之外无扩展需求，简版可维护 |
| D4 | 序列化 | MVP 用 Hessian（Java 友好、免 schema），Phase 2 加 Protobuf | 团队内 Java 为主，Hessian 降低接入摩擦 |
| D5 | 线程模型 | Java 21 虚拟线程承载 provider 业务与 consumer 同步等待 | 同步编程模型拿到高并发，规避异步回调复杂度 |
| D6 | 重试安全 | Failover 默认仅自动重试 NetworkException；TimeoutException 需 `@XrpcIdempotent` 显式 opt-in | 超时≠失败（结果不确定），强制保护清算类幂等敏感业务 |

## 3. 模块划分（Maven 多模块，内核 Spring-free）

```
xrpc/
├── xrpc-api/                    # 业务方可见：@XrpcService/@XrpcReference/@XrpcIdempotent、@SPI、
│                                #   RpcContext、异常体系、五个扩展点接口
├── xrpc-common/                 # 协议消息模型（内部）、常量、工具
├── xrpc-remoting/               # Netty：编解码、心跳、连接池、请求-响应关联
├── xrpc-cluster/                # 路由链、负载均衡、容错策略、地址列表管理
├── xrpc-registry/               # Registry SPI 抽象
├── xrpc-registry-nacos/         # Nacos 实现（注册+订阅+动态配置）
├── xrpc-serde-hessian/          # 序列化实现（Phase 2 增 xrpc-serde-protobuf）
├── xrpc-core/                   # 组装：代理工厂、调用管线、Filter 链、ServiceRepository
├── xrpc-spring-boot-starter/    # 唯一依赖 Spring 的模块（Boot 3.x autoconfigure）
└── xrpc-test/                   # 内存 Registry、echo 测试服务、集成/混沌测试
```

- 依赖方向单向：`starter → core → cluster/remoting/registry → api/common`。
- **兼容承诺范围：`xrpc-api` 全部公开类型 + 五个 SPI 接口。** 其余模块标注 `@Internal`，不承诺跨版本兼容。
- 内核（common/remoting/cluster/core）不依赖 Spring；Spring 集成全部收敛在 starter。

**权威内核部分（写死、`@Stable`）**：协议编解码、调用管线、代理工厂、连接池、请求关联、线程模型。
**模块化开口（SPI，共五个）**：`Serialization` / `LoadBalance` / `Registry` / `Filter` / `ClusterInvoker`。新开口以增量方式按需追加，不做预设计。

## 4. 协议设计（18 字节定长头 + 变长 body）

```
| magic(2B)=0xC0DE | ver(1B) | type(1B) | serde(1B) | flags(1B) | requestId(8B) | bodyLen(4B) | body(N) |
```

- `type`：REQUEST / RESPONSE / HEARTBEAT。
- `flags`（位标志）：oneway / attachments-present / compressed（预留）。
- REQUEST body：`{service, version, group, method, paramTypes[], args[], attachments{}}`。
- RESPONSE body：`{code, message, value | throwable}`；`code` 枚举对齐第 8 节异常分类。
- attachments 承载 traceId、token 等透传数据。
- 粘包拆包：`LengthFieldBasedFrameDecoder`；心跳：双向 `IdleStateHandler`——consumer 读空闲发 PING 保活，provider 收 PING 回 PONG、读空闲超时（未收到任何 PING/请求）则关闭连接。
- `ver` MVP 恒为 1；收到不识别版本回 `UnsupportedVersion` 错误码并断连，为协议升级预留。

## 5. 调用链路

**Consumer**：
1. `@XrpcReference` 注入的代理 → `InvokerInvocationHandler` 组装 `Invocation`（接口/方法/参数/attachments）。
2. `ClusterInvoker`（容错策略）→ 路由链过滤地址列表 → `LoadBalance` 选出目标节点。
3. 连接池取/建 Netty channel → Serialization 编码 → 发送，`pending map` 登记 `requestId → Promise + 超时任务`。
4. IO 线程收响应 → 解码 → complete Promise → 调用者线程返回。
5. Failover：按第 8 节语义决定是否换节点重试（默认 retries=2，仅 NetworkException）。

**Provider**：
1. IO 线程解帧 → 每请求分配一个虚拟线程。
2. Filter 链（鉴权/限流/指标/trace，按 order 排序）→ `ServiceRepository` 查找实现 → 反射调用。
3. 结果编码写回原 channel（复用请求关联连接）。

**优雅下线（Phase 3）**：shutdown hook → Nacos 注销 → 轮询等 in-flight 归零（30s 超时）→ 关闭 server。
**注册中心故障降级（Phase 3）**：Consumer 地址列表本地快照落盘，Nacos 不可用时读快照继续调用。

## 6. SPI 机制

- 扩展点接口定义于 `xrpc-api`，标注 `@SPI("默认实现名")`。
- `ExtensionLoader`：ServiceLoader 加载 + name 索引 + 进程内缓存；不含 IOC/AOP/动态字节码。
- 实现发现：`META-INF/services/`（标准 ServiceLoader 格式）。
- 配置解析优先级统一为：**方法级 > 接口级 > 应用级**。
  - MVP：`xrpc.properties` + 环境变量。
  - Phase 2：接 Nacos 配置监听，支持超时/权重/路由规则热更新。

## 7. 线程模型（Java 21 虚拟线程）

| 线程域 | 实现 | 说明 |
|--------|------|------|
| IO | Netty boss/worker EventLoopGroup | 编解码、心跳，不执行业务 |
| Provider 业务 | 默认 `newVirtualThreadPerTaskExecutor()` | 每请求一虚拟线程；保留有界平台线程池选项（CPU 密集型） |
| Consumer 同步 | 调用者线程 park 等 Promise | 虚拟线程下 park 廉价 |
| Consumer 异步 | 直接返回 `CompletableFuture` | 不阻塞调用者 |
| 调度 | 独立 `ScheduledExecutor` | 重连、心跳、超时扫描、pending map 清理 |

背压与内存控制：pending map 以 requestId 为键、响应到达或超时即移除；连接写水位（高低水位线）触发背压；in-flight 上限可配置。

## 8. 异常体系与重试语义

| 异常 | 语义 | 默认重试 |
|------|------|----------|
| `XrpcBizException` | 服务端业务逻辑抛出 | 否，直接上抛调用方 |
| `XrpcFrameworkException` | 序列化失败 / 服务不存在 / 非法参数 | 否 |
| `XrpcNetworkException` | 连接拒绝 / RST / 连接中断，**确定未执行** | 是，Failover 换节点（retries 默认 2） |
| `XrpcTimeoutException` | **结果不确定**（请求可能已执行） | 否；方法标注 `@XrpcIdempotent` 后允许 |

- 重试预算：单次调用总重试次数受 retries 约束，避免重试风暴。
- RESPONSE `code` 枚举与上表异常一一对应，跨网络传输后还原为对应异常类型抛出。

## 9. 实施路径（对齐功能清单）

**Phase 1（1-2 周）：能跑通调用**
- 全模块骨架 + 协议编解码 + Hessian + 动态代理（服务端暴露/客户端引用）+ Nacos 注册订阅（临时实例）+ 随机/轮询 LB + 同步调用 + 超时控制 + 心跳 + 连接池 + starter 自动装配。
- 验收：双进程 demo 调用成功；kill -9 provider 后 consumer 自动剔除地址并恢复。

**Phase 2（3-4 周）：基本治理**
- 加权轮询/加权随机/一致性哈希/最少活跃；Failover/Failfast/Failsafe/Forking；条件路由/标签路由；版本与分组；Nacos 动态配置热更新 + 配置优先级链。

**Phase 3（1-2 月）：生产可用**
- 滑动窗口限流；半开熔断（错误率+慢调用）；注册中心故障降级（本地快照）；优雅上下线；Micrometer 指标（QPS/RT/成功率）；TraceId 透传；Token 鉴权；TLS 可选传输。

**Phase 4（按需）**：异步/单向调用、泛化调用、多协议共存。gRPC/Triple 兼容已明确排除。

## 10. 测试策略

- **单元**：协议编解码 round-trip（含畸形帧）、LB 分布均匀性（卡方）、容错状态机、配置优先级链、ExtensionLoader。
- **集成**：Testcontainers 起 Nacos standalone，双进程 demo 断言调用成功与地址推送。
- **混沌**（对齐既有 m2-failover 验收习惯）：kill -9 provider、注册中心断连、慢响应注入；验收指标 = 调用成功率 + 地址列表收敛时间 + in-flight 归零。
- **性能**：JMH 编解码基准；echo 压测脚本输出 QPS/P99 报告。

## 11. 开放问题（进入实现前需确认）

无——模块形态、内核权威范围、五个 SPI 点、异常-重试语义均已定稿。实现期如需开放第六个 SPI 点，按 ADR D1 的增量原则处理。
