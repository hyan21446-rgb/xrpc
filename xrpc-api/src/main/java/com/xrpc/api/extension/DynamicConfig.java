package com.xrpc.api.extension;

import com.xrpc.api.annotation.SPI;

/**
 * SPI (7th extension point): dynamic configuration with push updates. Backs
 * router rules, timeouts, weights - anything that must change without
 * redeploy. The precedence chain stays method-level > interface-level >
 * application-level; hot updates simply re-source the coarser levels.
 */
@SPI("memory")
public interface DynamicConfig extends AutoCloseable {

    String get(String dataId, String group, long timeoutMillis) throws Exception;

    /** Publish-and-notify; used by tests and admin tooling. */
    void publish(String dataId, String group, String content) throws Exception;

    void addListener(String dataId, String group, ConfigListener listener) throws Exception;

    void removeListener(String dataId, String group, ConfigListener listener);

    @Override
    void close() throws Exception;

    interface ConfigListener {

        void onChange(String dataId, String content);
    }
}
