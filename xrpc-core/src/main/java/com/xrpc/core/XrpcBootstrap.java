package com.xrpc.core;

import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.ClusterInvoker;
import com.xrpc.api.extension.Filter;
import com.xrpc.api.extension.Registry;
import com.xrpc.api.extension.Serialization;
import com.xrpc.api.spi.ExtensionLoader;
import com.xrpc.cluster.router.RouterChain;
import com.xrpc.cluster.router.TagRouter;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.core.filter.CircuitBreakerFilter;
import com.xrpc.core.consumer.InvokerInvocationHandler;
import com.xrpc.core.consumer.RemoteNodeInvoker;
import com.xrpc.core.consumer.ServiceDirectory;
import com.xrpc.core.server.ProviderServerHandler;
import com.xrpc.core.server.ServiceRepository;
import com.xrpc.registry.memory.InMemoryRegistry;
import com.xrpc.remoting.client.XrpcClient;
import com.xrpc.remoting.server.XrpcServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Kernel facade assembling transport, registry, cluster and proxies.
 * Spring-free; the starter is a thin layer over this class.
 */
public final class XrpcBootstrap implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(XrpcBootstrap.class);

    /** Shared JSON mapper for admin/service-test argument deserialization. */
    private static final com.fasterxml.jackson.databind.ObjectMapper ADMIN_JSON =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private final XrpcSettings settings;
    private final Registry registry;
    private final com.xrpc.api.extension.DynamicConfig dynamicConfig;
    private final Serialization serialization;
    private final java.util.Map<Byte, Serialization> serializationsById;
    private final ServiceRepository repository = new ServiceRepository();
    private final XrpcClient client = new XrpcClient();
    private final java.util.concurrent.ExecutorService asyncExecutor =
            java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
    private final List<Filter> filters = new CopyOnWriteArrayList<>();
    private final List<ServiceDirectory> directories = new CopyOnWriteArrayList<>();
    private final List<ExportedService> exported = new CopyOnWriteArrayList<>();
    private final List<RegisteredConfigListener> configListeners = new CopyOnWriteArrayList<>();

    private volatile XrpcServer server;
    private volatile com.xrpc.core.server.HttpJsonServer httpServer;
    private volatile ProviderServerHandler providerHandler;
    private volatile String host;

    private XrpcBootstrap(XrpcSettings settings, Registry registry,
                          com.xrpc.api.extension.DynamicConfig dynamicConfig) {
        this.settings = settings;
        this.registry = registry;
        this.dynamicConfig = dynamicConfig;
        this.serialization = ExtensionLoader.get(Serialization.class, settings.serialization());
        java.util.Map<Byte, Serialization> byId = new java.util.HashMap<>();
        for (Serialization candidate : ExtensionLoader.all(Serialization.class)) {
            byId.putIfAbsent(candidate.id(), candidate);
        }
        byId.putIfAbsent(serialization.id(), serialization);
        this.serializationsById = java.util.Map.copyOf(byId);
        if (settings.traceEnabled()) {
            filters.add(new com.xrpc.core.filter.TraceIdFilter());
        }
    }

    public static XrpcBootstrap start(XrpcSettings settings, Registry registry) {
        return start(settings, registry, null);
    }

    public static XrpcBootstrap start(XrpcSettings settings, Registry registry,
                                      com.xrpc.api.extension.DynamicConfig dynamicConfig) {
        XrpcBootstrap bootstrap = new XrpcBootstrap(settings, registry, dynamicConfig);
        if (settings.adminPort() > 0) {
            bootstrap.startAdmin();
        }
        return bootstrap;
    }

    /** Convenience for JVM-local mode (tests, demos): in-memory registry + defaults. */
    public static XrpcBootstrap inMemory() {
        return start(XrpcSettings.builder().build(), new InMemoryRegistry());
    }

    public XrpcBootstrap addFilter(Filter filter) {
        if (server != null) {
            log.warn("filter {} added after server start: it applies to consumers/proxies created later, "
                    + "not to the already-running provider chain", filter.getClass().getSimpleName());
        }
        filters.add(filter);
        filters.sort(java.util.Comparator.comparingInt(Filter::order));
        return this;
    }

    /** Trace propagation (traceId stamping + MDC). On by default via settings. */
    public XrpcBootstrap enableTracing() {
        return addFilter(new com.xrpc.core.filter.TraceIdFilter());
    }

    /** Provider token gate; supplier allows rotation via dynamic config. */
    public XrpcBootstrap enableTokenAuth(java.util.function.Supplier<String> expectedToken) {
        return addFilter(new com.xrpc.core.filter.TokenAuthFilter(expectedToken));
    }

    /** Provider rate limiting; rules from dynamic config, absent rules = unlimited. */
    public XrpcBootstrap enableRateLimit() {
        return addFilter(new com.xrpc.core.filter.RateLimitFilter(dynamicConfig));
    }

    /** Consumer circuit breaker; rules from dynamic config, absent rules = defaults. */
    public XrpcBootstrap enableCircuitBreaker() {
        return addFilter(new com.xrpc.core.filter.CircuitBreakerFilter(dynamicConfig));
    }

    public synchronized <T> void export(Class<T> interfaceClass, T impl, String group, String version) {
        for (java.lang.reflect.Method m : interfaceClass.getMethods()) {
            com.xrpc.api.annotation.XrpcMethod anno =
                    m.getAnnotation(com.xrpc.api.annotation.XrpcMethod.class);
            if (anno != null && anno.oneway() && m.getReturnType() != void.class) {
                throw new IllegalStateException("oneway method must return void: " + m);
            }
        }
        repository.register(interfaceClass, impl, group, version);
        ensureServerStarted();
        try {
            ServiceInstance instance = ServiceInstance.of(localHost(), server.port());
            java.util.Map<String, String> meta = new java.util.HashMap<>();
            if (adminServer != null) {
                meta.put("adminPort", String.valueOf(adminServer.port()));
            }
            if (settings.tags() != null && !settings.tags().isBlank()) {
                meta.put("tags", settings.tags().trim());           // TagRouter gray release
            }
            if (settings.weight() > 0) {
                meta.put("weight", String.valueOf(settings.weight())); // weighted-random LB
            }
            if (httpServer != null) {
                meta.put("httpPort", String.valueOf(httpServer.port())); // multi-protocol discovery
            }
            if (!meta.isEmpty()) {
                instance = new ServiceInstance(instance.instanceId(), instance.host(),
                        instance.port(), meta);
            }
            String serviceKey = com.xrpc.common.ServiceKey.build(group, interfaceClass.getName(), version);
            registry.register(serviceKey, instance);
            exported.add(new ExportedService(serviceKey, instance));
        } catch (Exception e) {
            throw new IllegalStateException("registry register failed", e);
        }
        log.info("exported {} as {}@{}", interfaceClass.getName(), group + ":" + version, server.port());
    }

    /** Interface-free reference: call a named service through GenericService. */
    public com.xrpc.api.generic.GenericService referGeneric(
            String serviceName, String version, ReferenceConfig config) {
        if (serviceName == null || serviceName.isEmpty()) {
            throw new IllegalArgumentException("generic reference needs a real serviceName");
        }
        config.serviceName(serviceName);
        if (version != null && !version.isEmpty()) {
            config.version(version);
        }
        return refer(com.xrpc.api.generic.GenericService.class, config);
    }

    /** Exports an implementation annotated with {@code @XrpcService}. */
    public void export(Object annotatedImpl) {
        com.xrpc.api.annotation.XrpcService anno =
                annotatedImpl.getClass().getAnnotation(com.xrpc.api.annotation.XrpcService.class);
        if (anno == null) {
            throw new IllegalArgumentException(annotatedImpl.getClass().getName() + " is not @XrpcService annotated");
        }
        Class<?> iface = anno.interfaceClass() != void.class
                ? anno.interfaceClass() : singleInterface(annotatedImpl);
        @SuppressWarnings("unchecked")
        Class<Object> typed = (Class<Object>) iface;
        export(typed, annotatedImpl, anno.group(),
                anno.version().isEmpty() ? com.xrpc.api.XrpcConstants.DEFAULT_VERSION : anno.version());
    }

    @SuppressWarnings("unchecked")
    public <T> T refer(Class<T> interfaceClass, ReferenceConfig config) {
        String version = config.version().isEmpty()
                ? com.xrpc.api.XrpcConstants.DEFAULT_VERSION : config.version();
        String serviceName = config.serviceName().isEmpty()
                ? interfaceClass.getName() : config.serviceName();
        String serviceKey = com.xrpc.common.ServiceKey.build(config.group(), serviceName, version);
        ServiceDirectory directory;
        try {
            if (!config.url().isEmpty()) {
                String[] hostPort = config.url().split(":");
                directory = ServiceDirectory.directUrl(serviceKey, hostPort[0], Integer.parseInt(hostPort[1]));
            } else if (settings.meshEnabled()) {
                String[] sidecar = settings.meshSidecar().split(":");
                if (sidecar.length != 2) {
                    throw new IllegalArgumentException("invalid meshSidecar: " + settings.meshSidecar());
                }
                // Mesh mode: the only "provider" is the local sidecar; routing
                // and discovery move to the sidecar plane.
                directory = ServiceDirectory.directUrl(serviceKey, sidecar[0],
                        Integer.parseInt(sidecar[1]));
            } else {
                directory = ServiceDirectory.subscribe(registry, serviceKey);
            }
        } catch (Exception e) {
            throw new IllegalStateException("subscribe failed for " + serviceKey, e);
        }
        directories.add(directory);

        RouterChain routerChain = buildRouterChain(serviceKey);
        ClusterInvoker cluster = ExtensionLoader.get(ClusterInvoker.class,
                config.cluster().isEmpty() ? settings.defaultCluster() : config.cluster());
        RemoteNodeInvoker nodeInvoker = new RemoteNodeInvoker(client, serialization, serializationsById);
        List<Filter> consumerFilters = filters.stream()
                .filter(f -> f.scope() == com.xrpc.api.extension.FilterScope.CONSUMER
                        || f.scope() == com.xrpc.api.extension.FilterScope.BOTH)
                .sorted(java.util.Comparator.comparingInt(Filter::order))
                .toList();
        InvokerInvocationHandler handler = new InvokerInvocationHandler(
                interfaceClass, config, settings, directory, routerChain, cluster, nodeInvoker,
                consumerFilters, asyncExecutor);
        return (T) Proxy.newProxyInstance(interfaceClass.getClassLoader(),
                new Class<?>[]{interfaceClass}, handler);
    }

    /** Static tag router + (optional) dynamic condition rules from DynamicConfig, hot-updated. */
    private RouterChain buildRouterChain(String serviceKey) {
        RouterChain chain = new RouterChain();
        chain.addRouter(new TagRouter());
        if (dynamicConfig != null) {
            String dataId = com.xrpc.api.XrpcConstants.ruleDataId(
                    com.xrpc.api.XrpcConstants.ROUTER_DATA_ID_PREFIX, serviceKey);
            String group = com.xrpc.api.XrpcConstants.CONFIG_GROUP;
            try {
                String initial = dynamicConfig.get(dataId, group, 3000);
                if (initial != null && !initial.isBlank()) {
                    chain.applyRuleText(initial);
                }
                com.xrpc.api.extension.DynamicConfig.ConfigListener listener = (id, content) ->
                        chain.applyRuleText(content == null ? "" : content);
                dynamicConfig.addListener(dataId, group, listener);
                configListeners.add(new RegisteredConfigListener(dataId, group, listener));
            } catch (Exception e) {
                log.warn("router rule subscription failed for {} (continuing with static routing): {}",
                        dataId, e.getMessage());
            }
        }
        return chain;
    }

    private synchronized void ensureServerStarted() {
        if (server != null) {
            return;
        }
        server = new XrpcServer(settings.serverPort(),
                providerHandler = new ProviderServerHandler(repository, serialization,
                        serializationsById, filters));
        try {
            server.start();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("server start interrupted", e);
        }
        if (settings.httpPort() > 0 && httpServer == null) {
            try {
                httpServer = new com.xrpc.core.server.HttpJsonServer(
                        settings.httpPort(), providerHandler);
                httpServer.start();
                log.info("HTTP/JSON protocol listening on {}", httpServer.port());
            } catch (Exception e) {
                throw new IllegalStateException("http/json server start failed", e);
            }
        }
    }

    private String localHost() {
        if (host == null) {
            try {
                host = InetAddress.getLocalHost().getHostAddress();
            } catch (Exception e) {
                host = "127.0.0.1";
            }
        }
        return host;
    }

    private static Class<?> singleInterface(Object impl) {
        Class<?>[] interfaces = impl.getClass().getInterfaces();
        if (interfaces.length != 1) {
            throw new IllegalArgumentException(impl.getClass().getName()
                    + " implements " + interfaces.length + " interfaces; specify interfaceClass explicitly");
        }
        return interfaces[0];
    }

    // ------------------------------------------------------------------
    // Admin view surface (consumed by the built-in AdminServer endpoint)
    // ------------------------------------------------------------------

    /** Admin view of one consumer reference. */
    public record ReferenceView(String serviceKey, int instanceCount, boolean restoredFromSnapshot) {
    }

    private volatile com.xrpc.core.admin.AdminServer adminServer;

    private void startAdmin() {
        try {
            adminServer = new com.xrpc.core.admin.AdminServer(this, settings.adminPort());
        } catch (java.io.IOException e) {
            throw new IllegalStateException("admin endpoint start failed on port " + settings.adminPort(), e);
        }
    }

    public String applicationName() {
        return settings.application();
    }

    /** Actual admin endpoint port, or 0 when the endpoint is disabled. */
    public int adminPort() {
        return adminServer == null ? 0 : adminServer.port();
    }

    public int rpcPort() {
        return server == null ? -1 : server.port();
    }

    public List<String> exportedServiceKeys() {
        return exported.stream().map(ExportedService::serviceKey).toList();
    }

    /**
     * Method-level view of an exported service for the admin console
     * (service-test page renders the signature list).
     */
    public List<java.util.Map<String, Object>> exportedMethods(String serviceKey) {
        com.xrpc.core.server.ServiceRepository.ServiceEntry entry = repository.find(serviceKey);
        if (entry == null) {
            return List.of();
        }
        return entry.methods().values().stream().map(me -> {
            java.lang.reflect.Method m = me.method();
            java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("name", m.getName());
            out.put("parameterTypes", java.util.Arrays.stream(m.getParameterTypes())
                    .map(Class::getName).toList());
            out.put("returnType", m.getReturnType().getName());
            out.put("idempotent", me.idempotent());
            return out;
        }).toList();
    }

    /**
     * Service test: invoke an exported method in this JVM (bypasses the wire;
     * verifies the implementation). Args arrive as JSON strings and are
     * deserialized against the method's declared parameter types.
     */
    public Object invokeExported(String serviceKey, String methodName, java.util.List<String> argsJson)
            throws Exception {
        com.xrpc.core.server.ServiceRepository.ServiceEntry entry = repository.find(serviceKey);
        if (entry == null) {
            throw new IllegalArgumentException("service not exported: " + serviceKey);
        }
        com.xrpc.core.server.ServiceRepository.MethodEntry me = entry.methods().values().stream()
                .filter(m -> m.method().getName().equals(methodName)
                        && m.method().getParameterCount() == argsJson.size())
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "method not found: " + methodName + "/" + argsJson.size() + " args"));
        java.lang.reflect.Method method = me.method();
        Object[] args = new Object[argsJson.size()];
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < argsJson.size(); i++) {
            args[i] = ADMIN_JSON.readValue(argsJson.get(i), types[i]);
        }
        try {
            return method.invoke(entry.impl(), args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw cause instanceof Exception ex ? ex : e;
        }
    }

    public List<ReferenceView> referenceViews() {
        return directories.stream()
                .map(d -> new ReferenceView(d.serviceKey(), d.instances().size(), d.restoredFromSnapshot()))
                .toList();
    }

    public java.util.Map<String, String> circuitBreakerStates() {
        return filters.stream()
                .filter(f -> f instanceof CircuitBreakerFilter)
                .map(f -> (CircuitBreakerFilter) f)
                .findFirst()
                .map(CircuitBreakerFilter::breakerStates)
                .orElse(java.util.Map.of());
    }

    /** Metrics bridge set by the starter when Micrometer is present. */
    private volatile com.xrpc.core.admin.MetricsProvider metricsProvider;

    public void metricsProvider(com.xrpc.core.admin.MetricsProvider provider) {
        this.metricsProvider = provider;
    }

    /** Actually bound RPC port (non-zero once exported; useful with serverPort(0)). */
    public int port() {
        return server == null ? 0 : server.port();
    }

    public java.util.List<java.util.Map<String, Object>> metricsSnapshot() {
        com.xrpc.core.admin.MetricsProvider provider = metricsProvider;
        return provider == null ? java.util.List.of() : provider.snapshot();
    }

    /**
     * Runtime gray-release lever (admin console): re-register every exported
     * service with updated tags over THIS process's registry connection — the
     * same-connection overwrite is native in Nacos 2.x, subscribers get the
     * push immediately. Empty/null tags clears the marker. A restart restores
     * the static xrpc.tags configuration.
     */
    public synchronized void retag(String tags) {
        boolean clear = tags == null || tags.isBlank();
        for (ExportedService es : exported) {
            ServiceInstance old = es.instance();
            java.util.Map<String, String> meta = new java.util.HashMap<>(old.metadata());
            if (clear) {
                meta.remove("tags");
            } else {
                meta.put("tags", tags.trim());
            }
            ServiceInstance updated = new ServiceInstance(old.instanceId(), old.host(),
                    old.port(), meta);
            try {
                registry.register(es.serviceKey(), updated);
            } catch (Exception e) {
                throw new IllegalStateException("retag re-register failed for "
                        + es.serviceKey() + ": " + e.getMessage(), e);
            }
            exported.set(exported.indexOf(es), new ExportedService(es.serviceKey(), updated));
        }
    }

    /**
     * Evict this process's services from the registry and drain in-flight
     * provider work without stopping the JVM (manual graceful-offline lever
     * for ops; the shutdown hook runs the same sequence on SIGTERM).
     *
     * @return true when all in-flight requests finished within 30s
     */
    public boolean drain() {
        for (ExportedService service : exported) {
            try {
                registry.unregister(service.serviceKey(), service.instance());
            } catch (Exception ignored) {
                // best effort during drain
            }
        }
        if (providerHandler != null) {
            try {
                return providerHandler.awaitIdle(30_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    @Override
    public synchronized void close() throws Exception {
        // graceful shutdown: 1) stop traffic at the source (registry eviction first)
        // 2) drain in-flight provider work before closing the server
        boolean drained = drain();
        if (!drained && providerHandler != null) {
            log.warn("shutdown proceeding with {} requests still in flight", providerHandler.inflight());
        }
        for (ServiceDirectory directory : directories) {
            directory.close();
        }
        if (dynamicConfig != null) {
            for (RegisteredConfigListener registered : configListeners) {
                dynamicConfig.removeListener(registered.dataId(), registered.group(), registered.listener());
            }
            dynamicConfig.close();
        }
        if (server != null) {
            server.close();
        }
        if (httpServer != null) {
            httpServer.close();
        }
        client.close();
        asyncExecutor.close();
        registry.close();
        if (adminServer != null) {
            adminServer.close();
        }
        log.info("xrpc bootstrap closed");
    }

    private record ExportedService(String serviceKey, ServiceInstance instance) {
    }

    private record RegisteredConfigListener(String dataId, String group,
                                            com.xrpc.api.extension.DynamicConfig.ConfigListener listener) {
    }
}
