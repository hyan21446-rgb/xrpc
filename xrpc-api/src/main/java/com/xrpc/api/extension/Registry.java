package com.xrpc.api.extension;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;

import java.util.List;

/**
 * SPI: service registration and discovery. Implementations push instance-list
 * changes to {@link NotifyListener}s; consumers keep the last snapshot as local
 * fallback when the registry becomes unavailable.
 */
@SPI("nacos")
public interface Registry extends AutoCloseable {

    void register(String serviceKey, ServiceInstance instance) throws Exception;

    void unregister(String serviceKey, ServiceInstance instance) throws Exception;

    void subscribe(String serviceKey, NotifyListener listener) throws Exception;

    void unsubscribe(String serviceKey, NotifyListener listener) throws Exception;

    /** Last snapshot for the serviceKey (possibly stale; may be empty before first push). */
    List<ServiceInstance> cachedInstances(String serviceKey);

    @Override
    void close() throws Exception;

    interface NotifyListener {

        void onInstancesChanged(String serviceKey, List<ServiceInstance> instances);
    }
}
