package com.xrpc.admin;

import com.xrpc.admin.inspector.NacosInspector;
import com.xrpc.admin.inspector.RegistryInspector;
import com.xrpc.admin.inspector.ZkInspector;
import com.xrpc.admin.rule.NacosRuleStore;
import com.xrpc.admin.rule.RuleStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AdminConfig {

    @Bean(destroyMethod = "close")
    public RegistryInspector registryInspector(
            @Value("${xrpc.registry-type:nacos}") String type,
            @Value("${xrpc.registry-address:127.0.0.1:8848}") String address) throws Exception {
        return switch (type) {
            case "nacos" -> new NacosInspector(address);
            case "zookeeper" -> new ZkInspector(address);
            default -> throw new IllegalStateException(
                    "unsupported xrpc.registry-type '" + type + "' (nacos|zookeeper)");
        };
    }

    /** Rules always go through nacos config center in this version. */
    @Bean(destroyMethod = "close")
    public RuleStore ruleStore(
            @Value("${xrpc.rule-address:127.0.0.1:8848}") String ruleAddress) throws Exception {
        return new NacosRuleStore(ruleAddress);
    }
}
