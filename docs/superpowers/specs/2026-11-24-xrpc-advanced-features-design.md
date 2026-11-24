# xrpc 高级扩展功能设计：异步 / 单向 / 泛化 / 多协议 / 服务网格

**日期**：2026-11-24
**状态**：已实现（2026-11-24，8 步全部落地、65 项测试全绿）
**范围**：功能清单第五节中未实现的五项：异步调用、单向调用、泛化调用、多协议共存、服务网格

## 0. 背景与内核事实

设计基于对现有内核的探查，以下事实决定了方案走向：

- 传输层天然异步：`XrpcClient.request()` 返回 `CompletableFuture<MessageFrame>`，阻塞只发生在 `RemoteNodeInvoker.doInvoke` 最后一行 `.get()`
- 协议 header 的 `flags` 字节已预留 `FLAG_ONEWAY = 0x01`，全仓库无人读写；provider 端完全不读 flags
- 整条治理链（`Filter` → `ClusterInvoker` → `NodeInvoker` → `DefaultFilterChain.Terminal`）是同步签名 `Object invoke(...) throws Throwable`；`Invocation` 是 10 字段不可变快照，无调用语义位
- **现存缺陷**：header 的 `serdeId` 只被 provider 回显，provider 实际用的是启动时注入的单一 `Serialization`，不按请求分派——两端序列化配置必须一致，"多序列化可协商"并未生效
- `XrpcServer` 是单协议单端口，pipeline 在 `initChannel` 硬编码；`XrpcBootstrap.server` 是单字段
- `ExtensionLoader` 只能按 name 查 SPI 实现，不能按 `Serialization.id()` 反查
- 注册元数据现有 key：`adminPort` / `tags` / `weight`；serviceKey（`[group/]接口名:version`）不含协议信息

## 1. 异步调用（CompletableFuture 返回值）

### API

接口方法直接声明返回 `CompletableFuture<T>`，无需额外注解，`@XrpcReference` 接入方式不变：

```java
public interface OrderService {
    CompletableFuture<Order> queryAsync(String orderId);
}
```

### 机制

`InvokerInvocationHandler.invoke` 在构造 `RpcInvocation` 之后、进入 `DefaultFilterChain` 之前，检测 `method.getReturnType() == CompletableFuture.class`：

1. **调用线程**构造 Invocation（attachments 快照在调用线程完成，`xrpc.tag`/`xrpc.token` 等随请求固化），并把调用线程 MDC 中的 `xrpc.traceId`（若有）写入 attachments，保证虚拟线程内 `TraceIdFilter` 沿用同一 traceId
2. 返回 `CompletableFuture.supplyAsync(() -> chain.next(invocation), virtualExecutor)`——整条同步治理链（限流、熔断、failover 重试、trace、metrics）在虚拟线程中原样执行
3. 异常解包：`supplyAsync` 的失败会包成 `CompletionException`，用 `handle` 还原成原始异常（`XrpcBizException`/`XrpcTimeoutException`/`XrpcNetworkException`/`XrpcFrameworkException`）作为 future 的 cause，调用方 `join()` 拿到的异常类型与同步调用完全一致

虚拟线程执行器归 `XrpcBootstrap` 所有（`Executors.newVirtualThreadPerTaskExecutor()`），`close()` 时关闭。

### 语义与边界

- 超时、重试、幂等规则与同步调用一致（都在同步链内生效）
- `future.cancel(true)` 中断虚拟线程，阻塞的 `.get()` 抛 `InterruptedException` → 映射为 `XrpcTimeoutException`（结果不确定，与超时同语义）；provider 侧仍会执行完该请求
- 不做：全异步调用链（Filter/Cluster 加异步 SPI）——虚拟线程方案下端到端已经不阻塞平台线程，收益不足以抵消对现有同步语义的破坏风险
- 返回 `CompletableFuture` 的泛型 `T` 不解析：同步链返回的是反序列化结果对象，运行时类型即 `T`（擦除后安全）

### 测试

`EndToEndTest` 新增：异步返回值正确；业务异常作为 cause 传播且类型不变；并发 10 个各 sleep 100ms 的 future 总耗时 < 300ms（证明未串行化）；超时异常类型。

## 2. 单向调用（oneway）

### API

```java
public interface AuditService {
    @XrpcMethod(oneway = true)
    void record(String event);   // 返回类型必须为 void
}
```

`@XrpcMethod` 新增 `oneway` 布尔属性（默认 false）。`export()` 时校验：oneway 方法返回类型非 void → 抛 `IllegalStateException`。

### 机制

- `Invocation` 接口新增 `default boolean oneway() { return false; }`——default 方法不破坏现有实现（含测试中的匿名实现）；`RpcInvocation` 加 oneway 字段与新构造器，旧构造器保持兼容
- **consumer**：`InvokerInvocationHandler` 读方法注解填 oneway，并把 `retries` 置 0（尽力而为，不重试）；`RemoteNodeInvoker.doInvoke` 在 oneway 时 `flags |= FLAG_ONEWAY`，调用新增的 `XrpcClient.send(host, port, frame, timeout)`——只 `writeAndFlush`、不登记 pending、等写入完成即返回 null
- **provider**：`ProviderServerHandler.onFrame` 在 `dispatch` 之后 `if (request.hasFlag(FLAG_ONEWAY)) return;` 跳过 `writeResponse`；业务异常记 warn 日志（无人接收，日志是唯一线索）

### 错误语义

| 阶段 | 失败 | 行为 |
|---|---|---|
| 建连/写入 | 连接拒绝、写失败 | 抛 `XrpcNetworkException`（确定未发送） |
| 写入成功后 | provider 执行异常 | 静默，provider 记 warn |
| provider 不存在 | — | 静默（无响应可回） |

熔断/指标：oneway 返回 null 计为 `ok`。

### 测试

接口加 `@XrpcMethod(oneway = true) void notify(String)`，provider 实现记录到 `CountDownLatch` 并 sleep 200ms；断言调用耗时 < 100ms、latch 最终归零、返回 null。

## 3. 泛化调用（GenericService + POJO↔Map）

### API（xrpc-api）

```java
public interface GenericService {
    Object $invoke(String method, String[] parameterTypes, Object[] args);
}
```

Spring 接入——`@XrpcReference` 新增 `serviceName` 属性，当 `interfaceClass = GenericService.class` 时必填真实接口全限定名：

```java
@XrpcReference(interfaceClass = GenericService.class,
               serviceName = "com.acme.OrderService", version = "1.0.0")
private GenericService orderService;
```

纯 Java：`boot.referGeneric("com.acme.OrderService", version, ReferenceConfig.create())`。

### consumer 侧

`InvokerInvocationHandler` 构造时已知 `interfaceClass == GenericService.class` 与真实 `serviceName`。`invoke` 拦截 `$invoke`：从 `args[0..2]` 解包出 method / parameterTypes / actualArgs，构造 `RpcInvocation(serviceName, group, version, method, parameterTypes, actualArgs, attachments + {"xrpc.generic": "true"}, ...)`，其余路径与普通调用完全相同——serviceKey 由真实接口名构成，provider 侧 `ServiceRepository.findMethod` 无需改动。

### provider 侧（POJO↔Map 转换）

`ProviderServerHandler.dispatch` 在 `attachments["xrpc.generic"] == "true"` 时：

- **ungeneralize**（入参）：按 `method.method().getParameterTypes()[i]` 把 Map 表示转回 POJO——无参构造 + 字段/setter 赋值，List/数组递归，基本类型与 String 直接取
- **generalize**（返回）：POJO → `{"class": 类型全名, 字段名: 值(递归)}`，基本类型/String/集合/Map 原样

新类 `com.xrpc.core.generic.PojoGeneralizer`（static 工具），非泛化调用零影响。consumer 没有 POJO 类也能工作：入参是 Map，出参是 Map。

### 控制台联动（xrpc-admin）

服务测试页新增"调用方式"开关：**本地试调**（现有同 JVM 反射）/ **远程泛化**（新）。后端 `GenericInvoker`：admin 进程内起一个 `XrpcBootstrap`（registry = memory，不订阅），按实例 `host:rpcPort` **直连** `referGeneric`，参数从现有 `/api/invoke` 的 JSON 字符串解析为 Map/List/基本类型直接作为泛化入参，返回 Map 原样 JSON 输出。参数类型取自现有 `/api/methods`。

这样控制台能测**任意远程实例**并走完整网络栈（序列化/超时/熔断），补上之前的遗留项。

### 测试

`EndToEndTest`：泛化调 `echo(String)` 返回 String 不变；新增 POJO 方法 `User create(User)`（consumer 侧以 Map 传入、以 Map 收回，校验字段）；业务异常经泛化路径类型不变。

## 4. 多协议共存

### 4a. serdeId 协商修复（基础）

- `ExtensionLoader` 新增 `<T> List<T> all(Class<T>)`（加载某 SPI 的全部实现）
- `XrpcBootstrap` 构造时加载全部 `Serialization`，建 `Map<Byte, Serialization> byId`，settings 指定的为 consumer 侧默认
- `ProviderServerHandler.dispatch` 按 `request.serdeId()` 选 Serialization 反序列化，响应用同一实现序列化并回显 id；未知 id → `SERIALIZE_ERROR "unknown serde id X"`
- 测试：provider 配 hessian、consumer 配 json 调用成功（现有 `JsonSerdeEndToEndTest` 是两端同配置，新增异构用例）

### 4b. HTTP/JSON 协议端口

配置 `xrpc.http-port`（默认 0 = 关闭）。开启时 `export()` 懒启动 `HttpJsonServer`（JDK `com.sun.net.httpserver.HttpServer`，与 `AdminServer` 同技术栈，零新依赖；HTTP/JSON 定位是调试与跨语言入口，非高性能路径）。

```
POST /xrpc/{interfaceName}/{version}/{method}[?types=a,b,c]
Content-Type: application/json
{"args": [...], "attachments": {"xrpc.tag": "gray"}}

200 {"code": 0, "data": ...}
200 {"code": 1, "message": "BizException: ..."}
```

- 参数类型：优先 `?types=` 显式指定；缺省按方法名 + args 数量在 `ServiceRepository` 匹配，重载歧义返回 `BAD_REQUEST`
- 数据转换：Jackson `convertValue(argNode, paramType)` 到参数类型；返回值 Jackson 直接序列化
- **完全复用 `dispatch`**：构造 `XrpcRequest` → `ProviderServerHandler.dispatch(req)` → `XrpcResponse` → JSON。Filter 链、反射调用、异常映射一个不漏。`dispatch` 从 private 改为包可见
- 注册元数据新增 `httpPort`，控制台拓扑页显示 `http:20883` 徽标

测试：起随机 http 端口，`HttpClient` 发正常请求与业务异常请求；demo 用 curl 验证。

## 5. 服务网格（mesh 模式 + 内置 sidecar）

### 5a. mesh 模式（consumer 侧）

配置：`xrpc.mesh-enabled=false`、`xrpc.mesh-sidecar=127.0.0.1:20890`。

开启后 `refer()`：

- `ServiceDirectory.directUrl(serviceKey, sidecarHost, sidecarPort)`——单实例即 sidecar，不订阅注册中心、不做客户端 LB
- 每次调用 attachments 自动加 `xrpc.target-service = serviceKey`（外部 sidecar 如 Envoy 需要的路由依据）
- 灰度 tag 等附件照常透传，路由决策由 sidecar 承担

provider 侧不改：照常注册（sidecar 通过注册中心发现 provider）。纯 Java：`XrpcSettings.builder().meshEnabled(true).meshSidecar("host:port")`。

### 5b. 内置参考 sidecar（新模块 `xrpc-sidecar`）

依赖 `remoting` / `cluster` / `registry-memory` / `serde-hessian`，不依赖 core 的 provider 逻辑——它是纯转发面。

- 监听单端口（默认 20890），`XrpcServer(port, new SidecarHandler(...))` 复用传输层
- 收到请求帧：按 header serdeId 选 Serialization 反序列化 `XrpcRequest`，由 `serviceName/group/version` 构造 serviceKey，**按需订阅**注册中心（首次见到某 serviceKey 时 `subscribe`，缓存 `ServiceDirectory`）
- 路由与 LB：对 `directory.instances()` 跑 `TagRouter`（读 `attachments["xrpc.tag"]`）+ random LB 选实例——**复用 cluster 模块**，灰度语义在 sidecar 侧一致
- 转发：**原样转发请求 body 字节**（未修改，零额外序列化），只换 requestId 做 session 关联；超时取 `XrpcRequest.timeoutMillis`；provider 响应帧换回原 requestId 写回 consumer
- 启动类 `com.xrpc.mesh.SidecarMain`，参数 `--port` / `--registry-type` / `--registry-address`；简单转发计数日志

### 测试与 demo

- 单测（sidecar 模块）：`InMemoryRegistry` + provider(bootstrap) + sidecar + mesh consumer 四者同 JVM，调用成功；带 `xrpc.tag=gray` 经 sidecar 仍正确落到 gray 实例
- demo：起 sidecar 20890，起 mesh consumer（`--xrpc.mesh-enabled=true --xrpc.mesh-sidecar=127.0.0.1:20890`），echo 返回值 `@20881`/`@20882` 证明经 sidecar 到达真实 provider

## 6. 实现顺序（按依赖）

1. `Invocation.oneway()` default 方法 + `@XrpcMethod.oneway`（基础）
2. serdeId 协商修复（多协议前置，独立缺陷修复）
3. 异步调用
4. 单向调用
5. 泛化调用（core）→ 控制台远程泛化联动
6. HTTP/JSON 端口
7. mesh 模式 + `xrpc-sidecar` 模块
8. 文档：接入指南新增 §13–§16，README 特性，功能清单状态改 ✅

每步独立提交、全量回归。

## 7. 明确不做（YAGNI）

- 全异步调用链 SPI（Filter/Cluster/NodeInvoker 异步版本）
- gRPC/Triple 兼容、protobuf
- Istio xDS 控制面对接
- sidecar 的控制面（配置下发、xDS）、mTLS
- HTTP/JSON 的 GET/流式/大负载优化

## 8. 风险

| 风险 | 缓解 |
|---|---|
| 异步路径 traceId/MDC 不跨线程 | 调用线程固化 traceId 进 attachments，测试断言 provider 日志 traceId 一致 |
| `Invocation` 加字段破坏现有实现 | 用 default 方法，旧构造器保留，全量回归 |
| HTTP 端口暴露面扩大 | 默认关闭（0），文档标注仅内网 |
| sidecar 反序列化开销 | 只反序列化读 header 级字段，body 字节原样转发 |
| 泛化 POJO 转换边界（继承、泛型、嵌套集合） | 首版覆盖无参构造 + 同类型字段 + List/Map 递归，不支持泛型擦除还原，文档注明 |
