package com.xrpc.registry.memory;

import com.xrpc.api.extension.DynamicConfig;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * JVM-local dynamic config: publish notifies all listeners synchronously.
 * Local-mode default and the test workhorse for hot-update semantics.
 */
public class InMemoryDynamicConfig implements DynamicConfig {

    private final ConcurrentHashMap<String, String> store = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<ConfigListener>> listeners =
            new ConcurrentHashMap<>();

    @Override
    public String get(String dataId, String group, long timeoutMillis) {
        return store.get(fullKey(dataId, group));
    }

    @Override
    public void publish(String dataId, String group, String content) {
        List<ConfigListener> list = listeners.get(fullKey(dataId, group));
        if (list != null) {
            for (ConfigListener listener : list) {
                try {
                    listener.onChange(dataId, content);
                } catch (Throwable t) {
                    // listener bugs must not break the publish loop
                }
            }
        }
        if (content == null) {
            store.remove(fullKey(dataId, group));
        } else {
            store.put(fullKey(dataId, group), content);
        }
    }

    @Override
    public void addListener(String dataId, String group, ConfigListener listener) {
        listeners.computeIfAbsent(fullKey(dataId, group), k -> new CopyOnWriteArrayList<>())
                .addIfAbsent(listener);
    }

    @Override
    public void removeListener(String dataId, String group, ConfigListener listener) {
        List<ConfigListener> list = listeners.get(fullKey(dataId, group));
        if (list != null) {
            list.remove(listener);
        }
    }

    @Override
    public void close() {
        // static-lifetime store by design
    }

    private static String fullKey(String dataId, String group) {
        return group + "/" + dataId;
    }
}
