# xrpc

团队内部通用 Java RPC 框架。架构立场：**权威内核 + 七个 SPI 开口**——协议、调用管线、连接池、线程模型为稳定内核（出了问题框架全责）；序列化、负载均衡、注册中心、Filter、容错、路由、动态配置七个点开放扩展。

完整设计见 [docs/superpowers/specs/2026-11-23-xrpc-design.md](docs/superpowers/specs/2026-11-23-xrpc-design.md)，接入指南见 [docs/接入指南.md](docs/接入指南.md)，性能数据见 [docs/性能基准.md](docs/性能基准.md)。

## 特性

- **协议**：18 字节定长头（`0xC0DE`）+ 变长 body，`LengthFieldBasedFrameDecoder` 粘拆包，双向心跳保活
- **线程模型**：Netty IO 线程与业务隔离，provider 每请求一个虚拟线程（Java 21）
- **注册发现**：Nacos（注册 + 动态配置二合一）/ ZooKeeper / 内存实现（本地模式与测试）
- **容错**：failover / failfast / failsafe / forking（并行最快者胜）
- **负载均衡**：random / roundrobin / weighted-roundrobin（平滑加权）/ weighted-random / leastactive / consistenthash
- **路由**：条件路由（`when => then`，host/port 白黑名单，热更）+ 标签路由（灰度：带标请求优先同标实例、无标请求隔离灰度实例、无匹配回退不黑洞）+ 实例权重分流
- **治理**：traceId 透传（MDC 日志关联）、滑动窗口限流（热更新）、半开熔断（热配置）、Token 鉴权、运行时打标（免重启改实例标签）
- **韧性**：注册中心故障时本地快照降级、优雅上下线（注销 → 排空 inflight → 关服）
- **可观测**：Micrometer 指标（`xrpc.calls`，service/method/side/outcome 标签）+ 实例内建 admin 端点（指标/熔断/方法/元数据）
- **调用形态**：同步 / `CompletableFuture` 异步（治理链在虚拟线程原样执行）/ `oneway` 单向（协议标志位，不写回响应）/ `GenericService` 泛化（无接口 jar，POJO↔Map）
- **多协议共存**：xrpc 二进制 + HTTP/JSON 平行端口（同一 filter 链），serdeId 按请求头协商，两端配置不必一致
- **服务网格**：consumer mesh 模式直连 sidecar + 内置参考 sidecar（透明转发、TagRouter + LB、body 字节原样转发）
- **运维控制台**：独立部署的 `xrpc-admin`——服务拓扑、QPS/RT 趋势、熔断聚合、规则热更（路由表单化）、服务测试（本地试调/远程泛化）、应用依赖拓扑；动态打标与一键 drain 免重启
- **配置优先级**：方法级（`@XrpcMethod`）> 接口级（`@XrpcReference`）> 应用级（settings/properties）

## 重试语义（对账/清算类业务必读）

| 异常 | 语义 | 默认重试 |
|------|------|---------|
| `XrpcBizException` | 业务逻辑抛出 | 否 |
| `XrpcFrameworkException` | 序列化/无服务/鉴权/限流/熔断 | 否 |
| `XrpcNetworkException` | 连接拒绝/RST，**确定未执行** | **是**（Failover 换节点） |
| `XrpcTimeoutException` | **结果不确定**（可能已执行） | 否，除非方法标注 `@XrpcIdempotent` |

**超时 ≠ 失败**：超时后结果未知，框架默认不重试；幂等方法用 `@XrpcIdempotent` 显式放行重试。

## 快速开始

```xml
<dependency>
    <groupId>com.xrpc</groupId>
    <artifactId>xrpc-spring-boot-starter</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

```yaml
xrpc:
  application: order-service
  registry-type: nacos          # memory | nacos | zookeeper
  registry-address: 127.0.0.1:8848
  port: 20880
  admin-port: 0                 # 可选：开启后可被运维控制台轮询/操作（仅内网）
  tags: ""                      # 可选：实例灰度标签，如 gray（逗号分隔多标签）
  weight: 0                     # 可选：加权 LB 的实例权重，0 = 默认 100
  http-port: 0                  # 可选：额外 HTTP/JSON 协议端口，0 = 关闭
```

```java
// provider
@XrpcService(version = "1.0.0")
public class OrderServiceImpl implements OrderService { ... }

// consumer
@Component
public class OrderClient {
    @XrpcReference(timeout = 500, retries = 2)
    private OrderService orderService;
}
```

Spring-free 场景（纯 Java）：

```java
try (XrpcBootstrap boot = XrpcBootstrap.start(settings, new NacosRegistry("127.0.0.1:8848"))) {
    boot.export(OrderService.class, new OrderServiceImpl(), "", "1.0.0");
    OrderService ref = boot.refer(OrderService.class, ReferenceConfig.create());
}
```

## 模块结构

```
xrpc-api               # 兼容承诺层：注解、7 个扩展点、异常体系、RpcContext、ExtensionLoader
xrpc-common            # 协议消息模型（内部）
xrpc-remoting          # Netty：编解码、心跳、连接池、请求-响应关联
xrpc-protocol/         # 协议家族（serdeId 可插拔序列化实现）
  xrpc-serde-hessian   #   Hessian2（serde id=1，默认）
  xrpc-serde-json      #   JSON（serde id=3，Jackson，可读负载/跨语言友好）
xrpc-registry/         # 注册中心家族（Registry SPI 实现可插拔）
  xrpc-registry-memory #   内存实现（本地模式/测试）
  xrpc-registry-nacos  #   Nacos（注册 + 动态配置二合一）
  xrpc-registry-zookeeper # ZooKeeper（临时节点，会话断开自动剔除）
xrpc-cluster           # LB、容错、路由链
xrpc-core              # 组装：XrpcBootstrap、代理、Filter 链、治理组件、内建 admin 端点、HTTP/JSON 协议
xrpc-sidecar           # 参考服务网格 sidecar（透明转发 + TagRouter + LB）
xrpc-spring-boot-starter # 唯一依赖 Spring 的库模块（Boot 3.x）
xrpc-admin               # 独立运维控制台（Spring Boot，单页 UI 无构建链）
xrpc-test                # starter 集成测试 + demo 进程 + 吞吐量压测工具
```

依赖方向单向：`starter → core → cluster/remoting/registry → api/common`。

## 测试与验收

```bash
mvn install                     # 65 项测试全量回归
./scripts/m1-failover.sh 40     # kill -9 故障验收（双进程）
./scripts/demo-springboot.sh    # Spring Boot demo：provider + consumer（需本地 Nacos）

# 吞吐量/延迟压测（每档 3 轮取最佳，参数见 docs/性能基准.md）
mvn -q -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.bench.ThroughputBenchmark \
    -Dexec.args="--repeat=3 --warmup=1 --seconds=4"
```

Spring Boot demo 演示点：`@XrpcService`/`@XrpcReference` 注解接入、Nacos 订阅模式调用、业务异常传播语义、provider 日志中的虚拟线程与 traceId（MDC）。demo 代码在 `xrpc-test/src/main/java/com/xrpc/test/demo/boot/`。

灰度/控制台演示（双 provider + 常驻 consumer + 控制台）：

```bash
# 标准 provider（admin 端点 18091）
mvn -q -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.boot.ProviderApp \
    -Dexec.args="--spring.profiles.active=provider"
# 灰度 provider：tags=gray，另一个端口
mvn -q -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.boot.ProviderApp \
    -Dexec.args="--spring.profiles.active=provider --xrpc.port=20882 --xrpc.admin-port=18093 --xrpc.tags=gray"
# 常驻 consumer：1 call/s，每 10 次中 2 次带 xrpc.tag=gray（日志 [gray]/[std] 落点 @端口）
mvn -q -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.boot.ConsumerApp \
    -Dexec.args="--spring.profiles.active=consumer --loop"
# 控制台 http://127.0.0.1:18080
mvn -q -pl xrpc-admin exec:java -Dexec.mainClass=com.xrpc.admin.AdminApplication
```

验收基线：kill -9 provider 后 consumer 观察到 `XrpcNetworkException`（分类正确），provider 重启后自动恢复调用，consumer 无需重启。

## 运维控制台（xrpc-admin）

独立部署，不侵入业务进程。六个页面：

| 页面 | 能力 |
|---|---|
| 概览 | 服务/实例统计、QPS/RT/错误率实时面板 + 5 分钟趋势、引用关系 |
| 服务拓扑 | 注册中心实例列表（含 tag/权重徽标）、逐实例熔断状态、**打标**（动态灰度开关）、**drain**（摘流量） |
| 熔断状态 | 全实例熔断器聚合（CLOSED/OPEN/HALF_OPEN） |
| 规则管理 | 限流/熔断/条件路由规则发布（Nacos 热更），路由规则表单化生成 |
| 服务测试 | 选服务→加载方法→填 JSON 参数→调用，同 JVM 本地试调 |
| 依赖拓扑 | 应用级 consumer → provider 依赖图（含注册中心外的直连实例） |

完整说明（配置项、内建端点、操作语义、安全边界）见 [接入指南 §12](docs/接入指南.md#12-运维控制台xrpc-admin)。

## 性能基准

空实现 + loopback TCP + Hessian，每档 3 轮取最佳（Apple M5 10 核，压测时系统负载 12~17，**非空闲机器，读作保守下界**）：

| 场景 | QPS | P50 | P99 |
|---|---:|---:|---:|
| 同步，1 并发 | 16.6K | 52µs | 156µs |
| 同步，32 并发 | **85.5K** | 356µs | 700µs |
| 同步，128 并发 | 70.4K | 1.4ms | 7.3ms |
| 32 KB 报文，32 并发 | 13.2K（432 MB/s） | 2.0ms | 9.5ms |
| 异步，32 并发 | 57.8K | 473µs | 1.9ms |
| HTTP/JSON，32 并发 | 20.5K | 1.4ms | 3.7ms |
| provider 阻塞 2ms，128 并发 | 42.3K | 2.9ms | 5.8ms |

完整数据（报文大小梯度、尾延迟、各轮波动）、测量方法与已知瓶颈见 [docs/性能基准.md](docs/性能基准.md)。

## 兼容承诺

`xrpc-api` 全部公开类型 + 七个 SPI 接口（`Serialization` / `LoadBalance` / `Registry` / `Filter` / `ClusterInvoker` / `Router` / `DynamicConfig`）。其余为内核内部实现，不承诺兼容。
