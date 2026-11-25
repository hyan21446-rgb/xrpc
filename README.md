# xrpc

xrpc 是一个类 Dubbo 的轻量级 Java RPC 框架：服务提供方（provider）把一个接口暴露成远程服务，服务调用方（consumer）像调用本地方法一样调用它。底层基于 Netty 长连接和 Java 21 虚拟线程，支持 Spring Boot 注解接入，也可以纯 Java 使用。

[整体架构](#整体架构) · [快速开始](#快速开始) · [功能一览](#功能一览) · [调用异常与重试](#调用异常与重试) · [配置项](#配置项) · [运维控制台](#运维控制台) · [性能](#性能) · [项目结构](#项目结构) · [开发与测试](#开发与测试)

## 整体架构

![xrpc 整体架构图](docs/architecture.svg)

一次调用沿实线从左到右：业务代码 → 调用管线（代理、路由、负载均衡、容错）→ 客户端通信 ⇢ TCP ⇢ 服务端通信 → 执行管线（Filter 链、反射调用）→ 业务实现。虚线是围绕这条主路径的三件事：服务发现（注册中心）、治理与运维（xrpc-admin），以及底层的 SPI 扩展点。

可交互版本：[docs/architecture.html](docs/architecture.html)（下载后用浏览器打开），支持缩放、搜索，并可按"一次调用 / 服务发现 / 治理与运维 / SPI 扩展 / 多协议入口"分主题查看；每个组件都标注了对应的源码文件。

## 文档导航

| 文档 | 适合谁 | 内容 |
|---|---|---|
| **[接入指南](docs/接入指南.md)** | 用 xrpc 开发服务 | 从依赖、配置到灰度、限流熔断、异步调用、多协议的完整说明（16 章），按需查阅对应章节 |
| [性能基准](docs/性能基准.md) | 关心吞吐量和延迟 | 测量方法、测试数据、已知瓶颈 |
| [功能清单](类Dubbo_RPC框架功能清单.md) | 选型评估 | 与 Dubbo 功能逐项对照及实现状态 |
| [设计文档](docs/superpowers/specs/2026-11-23-xrpc-design.md) | 想了解内部实现或参与开发 | 内核与扩展点的架构决策 |

## 环境要求

- JDK 21+
- Spring Boot 3.x（使用注解接入时需要；纯 Java 用法不依赖 Spring）
- 注册中心（可选）：入门示例不需要；生产环境使用 Nacos 或 ZooKeeper

## 快速开始

下面用一个 `OrderService` 走完"定义接口 → provider 暴露 → consumer 调用"的全过程。示例不需要注册中心，两个进程即可跑通。

### 第 1 步：安装到本地仓库

框架尚未发布到远程 Maven 仓库，先克隆并安装到本地：

```bash
git clone https://github.com/hyan21446-rgb/xrpc.git
cd xrpc
mvn install        # 安装到 ~/.m2，同时跑完 65 项测试
```

### 第 2 步：定义接口

provider 和 consumer 都依赖这个接口，放在一个共享的 API 模块里：

```java
public interface OrderService {

    String createOrder(String userId, long amount);
}
```

### 第 3 步：provider 暴露服务

引入依赖：

```xml
<dependency>
    <groupId>com.xrpc</groupId>
    <artifactId>xrpc-spring-boot-starter</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

实现接口并标注 `@XrpcService`（`com.xrpc.api.annotation.XrpcService`）：

```java
@Service                                  // 先注册为 Spring bean
@XrpcService(version = "1.0.0")           // 再把这个 bean 暴露为 RPC 服务
public class OrderServiceImpl implements OrderService {

    @Override
    public String createOrder(String userId, long amount) {
        return "ORDER-" + userId + "-" + amount;
    }
}
```

> **两个注解都要写。** `@XrpcService` 只负责把 bean 暴露为 RPC 服务，不会把类注册成 Spring bean。实现类如果没被组件扫描到（比如不在启动类所在的包下），服务不会暴露，而且不会有任何报错。

配置 `application.yaml`：

```yaml
xrpc:
  application: order-provider    # 应用名，在注册中心和控制台中标识本应用
  port: 20880                    # RPC 监听端口
```

启动类就是一个普通的 Spring Boot 应用：

```java
@SpringBootApplication
public class ProviderApplication {

    public static void main(String[] args) {
        SpringApplication.run(ProviderApplication.class, args);
    }
}
```

### 第 4 步：consumer 调用

引入同一个依赖，然后在任意 Spring bean 的字段上标注 `@XrpcReference`：

```java
@Component
public class OrderClient {

    // url = 直连指定地址，不经过注册中心；version 必须与 provider 一致
    @XrpcReference(version = "1.0.0", url = "127.0.0.1:20880", timeout = 500)
    private OrderService orderService;

    public String placeOrder(String userId, long amount) {
        return orderService.createOrder(userId, amount);
    }
}
```

启动类（示例调用一次后退出，真实应用保持运行即可）：

```java
@SpringBootApplication
public class ConsumerApplication implements CommandLineRunner {

    @Autowired
    private OrderClient orderClient;

    public static void main(String[] args) {
        SpringApplication.run(ConsumerApplication.class, args).close();
    }

    @Override
    public void run(String... args) {
        System.out.println(orderClient.placeOrder("u-1001", 99));
    }
}
```

consumer 不对外提供服务，配置里只需要应用名：

```yaml
xrpc:
  application: order-consumer
```

### 第 5 步：启动

先启动 `ProviderApplication`，再启动 `ConsumerApplication`。consumer 输出：

```
ORDER-u-1001-99
```

### 接入注册中心

直连地址只适合开发和测试。生产环境中 provider 把地址注册到注册中心，consumer 从注册中心发现 provider，从而获得多实例负载均衡和故障转移。

provider 和 consumer 都加上注册中心配置（starter 已内置各注册中心实现，不需要额外依赖）：

```yaml
xrpc:
  registry-type: nacos              # nacos 或 zookeeper
  registry-address: 127.0.0.1:8848
```

然后把 consumer 的 `@XrpcReference` 中的 `url` 去掉。本地没有 Nacos 时可以用仓库里的 compose 文件启动：`docker compose -f infra/registry-env.yml up -d`。

### 不用 Spring

纯 Java 用法，同样零外部依赖：

```java
XrpcSettings settings = XrpcSettings.builder()
        .application("order-provider").serverPort(20880).build();

// provider 进程
try (Registry registry = new InMemoryRegistry();
     XrpcBootstrap provider = XrpcBootstrap.start(settings, registry)) {
    provider.export(OrderService.class, new OrderServiceImpl(), "", "1.0.0");
}

// consumer 进程：url 直连；走注册中心时把 url 换成 version("1.0.0")
try (XrpcBootstrap consumer = XrpcBootstrap.start(
        XrpcSettings.builder().application("order-consumer").build(), new InMemoryRegistry())) {
    OrderService orderService = consumer.refer(OrderService.class,
            ReferenceConfig.create().url("127.0.0.1:20880"));
    System.out.println(orderService.createOrder("u-1001", 99));
}
```

纯 Java 的 `export` 需要显式写出 version，与 `refer` 侧保持一致。更多用法见[接入指南 §2](docs/接入指南.md#2-声明服务)。

## 功能一览

| 你需要 | 怎么做 | 详见 |
|---|---|---|
| 设置超时和重试 | `@XrpcReference` / `@XrpcMethod` 的 `timeout`、`retries`；优先级：方法级 > 接口级 > 应用级 | [§2](docs/接入指南.md#2-声明服务) |
| 多版本、分组共存 | `version` / `group`，默认版本 `1.0.0` | [§2](docs/接入指南.md#2-声明服务) |
| 异步调用 | 接口方法返回 `CompletableFuture<T>` | [§13](docs/接入指南.md#13-异步与单向调用) |
| 单向调用（不等响应） | `@XrpcMethod(oneway = true)` | [§13](docs/接入指南.md#13-异步与单向调用) |
| 没有接口类也要调用 | 泛化调用 `GenericService.$invoke(...)` | [§14](docs/接入指南.md#14-泛化调用) |
| 负载均衡 | `random`（默认）、`roundrobin`、`weighted-roundrobin`、`weighted-random`、`leastactive`、`consistenthash` | [§2](docs/接入指南.md#2-声明服务) |
| 失败处理策略 | `failover`（默认，换节点重试）、`failfast`、`failsafe`、`forking` | [§3](docs/接入指南.md#3-调用与异常语义) |
| 灰度发布 | provider 配 `xrpc.tags`，consumer 请求带标签；也可在控制台动态打标 | [§5](docs/接入指南.md#5-灰度发布) |
| 按规则分流 | 条件路由 `when => then`，规则在 Nacos 中热更新 | [§6](docs/接入指南.md#6-路由规则) |
| 限流、熔断、鉴权 | 开启开关，规则热更新 | [§4](docs/接入指南.md#4-治理功能) |
| 排查调用链路 | traceId 自动透传并写入日志 MDC，一个请求在所有服务里的日志可以用同一个 id 串起来 | [§4.1](docs/接入指南.md#41-链路追踪默认开启) |
| 采集指标 | Micrometer 指标 `xrpc.calls`，可接 Prometheus | [§8](docs/接入指南.md#8-指标) |
| 用 curl 调用、跨语言 | 开启 `xrpc.http-port`，同一服务同时以 HTTP/JSON 暴露 | [§15](docs/接入指南.md#15-多协议共存) |
| 服务网格 | consumer 切换到 mesh 模式，直连 sidecar | [§16](docs/接入指南.md#16-服务网格) |
| 自己扩展 | 序列化、负载均衡、注册中心、Filter、容错、路由、动态配置七个扩展点 | [§10](docs/接入指南.md#10-自定义扩展) |

通信模型：Netty 长连接，自定义二进制协议（18 字节定长头）加心跳保活；provider 上的每个请求在独立的虚拟线程中执行，业务代码阻塞（等待数据库、调用下游）不会影响其他请求的收发。

## 调用异常与重试

接入前需要理解的唯一规则：**超时不等于失败**。超时只说明 consumer 没等到结果，请求可能已经在 provider 上执行了。

| 异常 | 含义 | 是否自动重试 |
|---|---|---|
| `XrpcBizException` | provider 的业务代码抛出异常 | 否 |
| `XrpcFrameworkException` | 序列化失败、服务不存在、鉴权或限流拒绝、熔断打开 | 否 |
| `XrpcNetworkException` | 连接被拒绝或重置，请求**确定没有执行** | 是（failover 换节点） |
| `XrpcTimeoutException` | **结果不确定**，可能已经执行 | 否，除非方法标注 `@XrpcIdempotent` |

扣款、扣库存等非幂等操作依赖这条默认规则就是安全的。确认幂等的方法可以放行重试：

```java
@XrpcIdempotent
String queryBalance(String accountId);
```

完整说明见[接入指南 §3](docs/接入指南.md#3-调用与异常语义)。

## 配置项

常用配置（均有默认值）：

| 配置 | 默认 | 说明 |
|---|---|---|
| `xrpc.application` | `default` | 应用名 |
| `xrpc.registry-type` | `memory` | `nacos`、`zookeeper` 或 `memory`（进程内，仅用于本地和测试） |
| `xrpc.registry-address` | `127.0.0.1:8848` | 注册中心地址 |
| `xrpc.port` | `20880` | provider 的 RPC 监听端口；不对外提供服务的 consumer 无需配置 |
| `xrpc.timeout-millis` | `1000` | 默认超时 |
| `xrpc.retries` | `2` | 默认重试次数 |
| `xrpc.tags` / `xrpc.weight` | 空 / `0` | 实例的灰度标签 / 负载均衡权重 |
| `xrpc.admin-port` | `0` | 内建 admin 端点端口，供运维控制台使用；`0` = 关闭。仅限内网 |
| `xrpc.http-port` | `0` | HTTP/JSON 协议端口；`0` = 关闭 |

全部配置项及说明见[接入指南 §1](docs/接入指南.md#1-依赖与配置)。

## 运维控制台

`xrpc-admin` 是独立部署的 Web 控制台，不侵入业务进程。业务实例配置 `xrpc.admin-port` 后即可被它管理。

| 页面 | 能力 |
|---|---|
| 概览 | 服务和实例统计、QPS / RT / 错误率趋势 |
| 服务拓扑 | 实例列表、熔断状态；**打标**（动态灰度开关）、**drain**（下线前摘流量） |
| 熔断状态 | 全部实例的熔断器状态 |
| 规则管理 | 发布限流、熔断、路由规则，即时生效 |
| 服务测试 | 选服务、填参数、直接调用 |
| 依赖拓扑 | 应用之间的调用关系图 |

启动方式和操作说明见[接入指南 §12](docs/接入指南.md#12-运维控制台xrpc-admin)。

## 性能

空实现方法、本机回环网络、Hessian 序列化下测得（Apple M5，压测时机器非空闲，数据偏保守）：

| 场景 | QPS | P50 | P99 |
|---|---:|---:|---:|
| 同步调用，1 并发 | 16.6K | 52µs | 156µs |
| 同步调用，32 并发 | 85.5K | 356µs | 700µs |
| 32 KB 报文，32 并发 | 13.2K（432 MB/s） | 2.0ms | 9.5ms |
| HTTP/JSON，32 并发 | 20.5K | 1.4ms | 3.7ms |
| provider 内等待 2ms，128 并发 | 42.3K | 2.9ms | 5.8ms |

完整数据、测量方法和已知瓶颈见[性能基准](docs/性能基准.md)。

## 项目结构

运行时各部分如何协作见[整体架构](#整体架构)；下面是代码模块的划分。

```
xrpc-api                   # 对外 API：注解、扩展点接口、异常体系
xrpc-common                # 协议消息模型
xrpc-remoting              # Netty 通信：编解码、心跳、连接管理
xrpc-protocol/             # 序列化实现（可插拔）
  xrpc-serde-hessian       #   Hessian2，默认
  xrpc-serde-json          #   JSON
xrpc-registry/             # 注册中心实现（可插拔）
  xrpc-registry-memory     #   内存实现
  xrpc-registry-nacos      #   Nacos
  xrpc-registry-zookeeper  #   ZooKeeper
xrpc-cluster               # 负载均衡、容错、路由
xrpc-core                  # 组装以上模块：启动、代理、Filter 链、HTTP/JSON 协议
xrpc-sidecar               # 服务网格 sidecar 参考实现
xrpc-spring-boot-starter   # Spring Boot 接入
xrpc-admin                 # 运维控制台
xrpc-test                  # 集成测试、示例程序、压测工具
```

依赖方向单向：`starter → core → cluster / remoting / registry → api / common`。

**设计原则：权威内核 + 七个 SPI 开口。** 协议、调用管线、连接管理、线程模型是稳定的内核，由框架负责；序列化、负载均衡、注册中心、Filter、容错、路由、动态配置七个点开放扩展。

**兼容承诺**：`xrpc-api` 中的全部公开类型和七个扩展点接口（`Serialization`、`LoadBalance`、`Registry`、`Filter`、`ClusterInvoker`、`Router`、`DynamicConfig`）。其余模块为内部实现，不承诺兼容。

架构图的源规格是 `docs/architecture.json`（每个组件都标注了对应的源码文件），`docs/architecture.svg` 与 `docs/architecture.html` 由它生成。

## 开发与测试

```bash
mvn install                                            # 65 项测试
./scripts/m1-failover.sh 40                            # 强杀 provider 后的故障恢复验收
./scripts/demo-springboot.sh                           # 示例程序（需要本地 Nacos）
mvn -q -pl xrpc-test exec:java \
    -Dexec.mainClass=com.xrpc.test.demo.bench.ThroughputBenchmark \
    -Dexec.args="--repeat=3 --warmup=1 --seconds=4"    # 吞吐量压测
```

示例程序源码在 `xrpc-test/src/main/java/com/xrpc/test/demo/boot/`，演示了注解接入、业务异常传播和灰度路由。

<details>
<summary>展开：灰度发布演示的启动命令</summary>

需要本地 Nacos。共四个进程：标准 provider、灰度 provider、持续调用的 consumer、控制台。

```bash
# 标准 provider
mvn -q -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.boot.ProviderApp \
    -Dexec.args="--spring.profiles.active=provider"
# 灰度 provider：带 gray 标签，监听另一个端口
mvn -q -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.boot.ProviderApp \
    -Dexec.args="--spring.profiles.active=provider --xrpc.port=20882 --xrpc.admin-port=18093 --xrpc.tags=gray"
# consumer：每秒调用一次，每 10 次中第 3、7 次带 gray 标签；日志里 [gray] 的调用落在 @20882，其余落在 @20881
mvn -q -pl xrpc-test exec:java -Dexec.mainClass=com.xrpc.test.demo.boot.ConsumerApp \
    -Dexec.args="--spring.profiles.active=consumer --loop"
# 控制台 http://127.0.0.1:18080
mvn -q -pl xrpc-admin exec:java -Dexec.mainClass=com.xrpc.admin.AdminApplication
```

</details>
