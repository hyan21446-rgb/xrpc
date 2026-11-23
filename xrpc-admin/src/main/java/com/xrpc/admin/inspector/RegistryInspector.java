package com.xrpc.admin.inspector;

import java.util.List;
import java.util.Map;

/** Enumerates services and instances straight from the registry. */
public interface RegistryInspector extends AutoCloseable {

    List<ServiceSummary> listServices();

    record ServiceSummary(String serviceKey, List<InstanceView> instances) {
    }

    record InstanceView(String instanceId, String host, int port,
                        int adminPort, Map<String, String> metadata) {
    }

    @Override
    void close();
}
