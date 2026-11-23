package com.xrpc.registry.nacos;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.PropertyKeyConst;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.Listener;
import com.alibaba.nacos.api.exception.NacosException;
import com.xrpc.api.extension.DynamicConfig;

import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Nacos-backed dynamic config. get() serves the last pushed snapshot (fast,
 * no blocking RPC on the call path); listeners receive push updates.
 */
public class NacosDynamicConfig implements DynamicConfig {

    private final ConfigService configService;
    private final ConcurrentHashMap<String, String> snapshots = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<ConfigListener, Listener> nacosListeners = new ConcurrentHashMap<>();

    public NacosDynamicConfig(String serverAddress) throws NacosException {
        Properties props = new Properties();
        props.setProperty(PropertyKeyConst.SERVER_ADDR, serverAddress);
        this.configService = NacosFactory.createConfigService(props);
    }

    @Override
    public String get(String dataId, String group, long timeoutMillis) throws Exception {
        String cached = snapshots.get(key(dataId, group));
        if (cached != null) {
            return cached;
        }
        String remote = configService.getConfig(dataId, group, timeoutMillis);
        if (remote != null) {
            snapshots.put(key(dataId, group), remote);
        }
        return remote;
    }

    @Override
    public void publish(String dataId, String group, String content) throws Exception {
        configService.publishConfig(dataId, group, content);
    }

    @Override
    public void addListener(String dataId, String group, ConfigListener listener) throws Exception {
        Listener nacosListener = new Listener() {
            @Override
            public Executor getExecutor() {
                return null; // notify on nacos client thread
            }

            @Override
            public void receiveConfigInfo(String configInfo) {
                if (configInfo == null) {
                    snapshots.remove(key(dataId, group));
                } else {
                    snapshots.put(key(dataId, group), configInfo);
                }
                listener.onChange(dataId, configInfo);
            }
        };
        nacosListeners.put(listener, nacosListener);
        configService.addListener(dataId, group, nacosListener);
    }

    @Override
    public void removeListener(String dataId, String group, ConfigListener listener) {
        Listener nacosListener = nacosListeners.remove(listener);
        if (nacosListener != null) {
            configService.removeListener(dataId, group, nacosListener);
        }
    }

    @Override
    public void close() throws Exception {
        configService.shutDown();
    }

    private static String key(String dataId, String group) {
        return group + "/" + dataId;
    }
}
