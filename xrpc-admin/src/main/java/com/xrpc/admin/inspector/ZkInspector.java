package com.xrpc.admin.inspector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.ExponentialBackoffRetry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** ZooKeeper flavor: services = children of /xrpc, instances = ephemeral children. */
public class ZkInspector implements RegistryInspector {

    private static final String BASE = "/xrpc";
    private final CuratorFramework client;
    private final ObjectMapper mapper = new ObjectMapper();

    public ZkInspector(String connectString) {
        this.client = CuratorFrameworkFactory.builder()
                .connectString(connectString)
                .sessionTimeoutMs(30_000)
                .connectionTimeoutMs(5_000)
                .retryPolicy(new ExponentialBackoffRetry(1_000, 3))
                .build();
        client.start();
        try {
            client.blockUntilConnected(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted connecting to zookeeper", e);
        }
    }

    @Override
    public List<ServiceSummary> listServices() {
        try {
            List<ServiceSummary> result = new ArrayList<>();
            for (String serviceKey : client.getChildren().forPath(BASE)) {
                List<InstanceView> views = new ArrayList<>();
                for (String instanceId : client.getChildren().forPath(BASE + "/" + serviceKey)) {
                    byte[] data = client.getData()
                            .forPath(BASE + "/" + serviceKey + "/" + instanceId);
                    JsonNode json = mapper.readTree(new String(data, java.nio.charset.StandardCharsets.UTF_8));
                    Map<String, String> metadata = new HashMap<>();
                    json.path("metadata").fields().forEachRemaining(e ->
                            metadata.put(e.getKey(), e.getValue().asText()));
                    views.add(new InstanceView(instanceId,
                            json.path("host").asText(), json.path("port").asInt(),
                            Integer.parseInt(metadata.getOrDefault("adminPort", "0")), metadata));
                }
                if (!views.isEmpty()) {
                    result.add(new ServiceSummary(serviceKey, views));
                }
            }
            return result;
        } catch (Exception e) {
            throw new IllegalStateException("zookeeper listServices failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        client.close();
    }
}
