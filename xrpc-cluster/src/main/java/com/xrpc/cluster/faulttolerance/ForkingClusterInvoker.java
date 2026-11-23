package com.xrpc.cluster.faulttolerance;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.exception.XrpcFrameworkException;
import com.xrpc.api.exception.XrpcTimeoutException;
import com.xrpc.api.extension.ClusterInvoker;
import com.xrpc.api.extension.LoadBalance;
import com.xrpc.api.extension.NodeInvoker;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.api.spi.ExtensionLoader;
import com.xrpc.api.XrpcConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Forking: fire N parallel attempts, first success wins, stragglers are
 * abandoned (their responses are discarded on arrival). Parallelism comes from
 * the {@code xrpc.forks} attachment (default 2); read-heavy critical-path
 * calls benefit most. Mind the write-amplification on non-idempotent methods.
 */
@SPI("forking")
public class ForkingClusterInvoker implements ClusterInvoker {

    private static final int DEFAULT_FORKS = 2;

    private static final ExecutorService FORKS = Executors.newVirtualThreadPerTaskExecutor();

    @Override
    public Object invoke(List<ServiceInstance> candidates, Invocation invocation, NodeInvoker nodeInvoker)
            throws Throwable {
        if (candidates.isEmpty()) {
            throw new XrpcFrameworkException("no provider available for " + invocation.serviceKey());
        }
        int forks = Math.min(parseForks(invocation), candidates.size());

        LoadBalance loadBalance = ExtensionLoader.get(LoadBalance.class,
                invocation.attachments().get(XrpcConstants.ATTACHMENT_KEY_LOADBALANCE));
        List<ServiceInstance> selected = pickDistinct(candidates, forks, loadBalance, invocation);

        CompletableFuture<Object> winner = new CompletableFuture<>();
        AtomicInteger pending = new AtomicInteger(selected.size());
        AtomicReference<Throwable> lastFailure = new AtomicReference<>();
        for (ServiceInstance target : selected) {
            FORKS.execute(() -> {
                try {
                    Object result = nodeInvoker.invoke(target, invocation);
                    winner.complete(result);
                } catch (Throwable t) {
                    lastFailure.set(t);
                } finally {
                    if (pending.decrementAndGet() == 0 && !winner.isDone()) {
                        winner.completeExceptionally(
                                lastFailure.get() == null ? new XrpcFrameworkException("all forks failed") : lastFailure.get());
                    }
                }
            });
        }
        try {
            return winner.get(invocation.timeoutMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new XrpcTimeoutException("forking: no winner within " + invocation.timeoutMillis() + "ms");
        }
    }

    private int parseForks(Invocation invocation) {
        String raw = invocation.attachments().get(XrpcConstants.ATTACHMENT_KEY_FORKS);
        try {
            return Math.max(1, raw == null ? DEFAULT_FORKS : Integer.parseInt(raw));
        } catch (NumberFormatException e) {
            return DEFAULT_FORKS;
        }
    }

    private List<ServiceInstance> pickDistinct(List<ServiceInstance> candidates, int count,
                                               LoadBalance loadBalance, Invocation invocation) {
        List<ServiceInstance> pool = new ArrayList<>(candidates);
        List<ServiceInstance> picked = new ArrayList<>(count);
        while (picked.size() < count && !pool.isEmpty()) {
            ServiceInstance choice = loadBalance.select(pool, invocation);
            picked.add(choice);
            pool.remove(choice);
        }
        return picked;
    }
}
