package com.xrpc.admin.inspector;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.naming.NamingService;
import com.alibaba.nacos.api.naming.pojo.Instance;
import com.alibaba.nacos.api.naming.pojo.ListView;

import java.util.ArrayList;
import java.util.List;

/** Nacos flavor: paged service enumeration + healthy ephemeral instances. */
public class NacosInspector implements RegistryInspector {

    private final NamingService naming;

    public NacosInspector(String serverAddress) throws Exception {
        java.util.Properties props = new java.util.Properties();
        props.setProperty(PropertyKeyConst.SERVER_ADDR, serverAddress);
        this.naming = NacosFactory.createNamingService(props);
    }

    @Override
    public List<ServiceSummary> listServices() {
        try {
            List<ServiceSummary> result = new ArrayList<>();
            ListView<String> page = naming.getServicesOfServer(1, 500);
            for (String serviceKey : page.getData()) {
                List<InstanceView> views = naming.getAllInstances(serviceKey).stream()
                        .filter(Instance::isHealthy)
                        .map(i -> new InstanceView(
                                i.getIp() + ":" + i.getPort(), i.getIp(), i.getPort(),
                                adminPortOf(i.getMetadata()), i.getMetadata()))
                        .toList();
                if (!views.isEmpty()) {
                    result.add(new ServiceSummary(serviceKey, views));
                }
            }
            return result;
        } catch (Exception e) {
            throw new IllegalStateException("nacos listServices failed: " + e.getMessage(), e);
        }
    }

    static int adminPortOf(java.util.Map<String, String> metadata) {
        String v = metadata == null ? null : metadata.get("adminPort");
        return v == null ? 0 : Integer.parseInt(v);
    }

    @Override
    public void close() {
        try {
            naming.shutDown();
        } catch (Exception ignored) {
            // best effort
        }
    }
}
