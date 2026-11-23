package com.xrpc.admin.rule;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.config.ConfigService;

/** Nacos flavor: plain config get/publish in the fixed {@code xrpc} group. */
public class NacosRuleStore implements RuleStore {

    private static final String GROUP = "xrpc";
    private final ConfigService config;

    public NacosRuleStore(String serverAddress) throws Exception {
        java.util.Properties props = new java.util.Properties();
        props.setProperty(PropertyKeyConst.SERVER_ADDR, serverAddress);
        this.config = NacosFactory.createConfigService(props);
    }

    @Override
    public String get(String dataId) {
        try {
            String content = config.getConfig(dataId, GROUP, 3000);
            return content == null ? "" : content;
        } catch (Exception e) {
            throw new IllegalStateException("nacos getConfig failed for " + dataId, e);
        }
    }

    @Override
    public void publish(String dataId, String content) {
        try {
            if (!config.publishConfig(dataId, GROUP, content)) {
                throw new IllegalStateException("nacos publishConfig returned false for " + dataId);
            }
        } catch (Exception e) {
            throw new IllegalStateException("nacos publishConfig failed for " + dataId, e);
        }
    }

    @Override
    public void close() {
        try {
            config.shutDown();
        } catch (Exception ignored) {
            // best effort
        }
    }
}
