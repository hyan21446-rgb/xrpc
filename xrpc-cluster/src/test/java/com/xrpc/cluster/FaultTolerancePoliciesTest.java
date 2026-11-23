package com.xrpc.cluster;

import com.xrpc.api.exception.XrpcFrameworkException;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.invocation.Invocation;
import com.xrpc.cluster.faulttolerance.FailsafeClusterInvoker;
import com.xrpc.cluster.faulttolerance.ForkingClusterInvoker;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FaultTolerancePoliciesTest {

    private static final class FixedInvocation implements Invocation {
        @Override
        public String serviceName() {
            return "test.Service";
        }

        @Override
        public String group() {
            return "";
        }

        @Override
        public String version() {
            return "1.0.0";
        }

        @Override
        public String methodName() {
            return "m";
        }

        @Override
        public String[] parameterTypes() {
            return new String[0];
        }

        @Override
        public Object[] arguments() {
            return new Object[0];
        }

        @Override
        public Map<String, String> attachments() {
            return Map.of();
        }

        @Override
        public String serviceKey() {
            return "test.Service:1.0.0";
        }

        @Override
        public boolean idempotent() {
            return false;
        }

        @Override
        public long timeoutMillis() {
            return 2000;
        }

        @Override
        public int retries() {
            return 0;
        }
    }

    @Test
    void failsafeSwallowsFailureAndReturnsNull() {
        FailsafeClusterInvoker failsafe = new FailsafeClusterInvoker();
        Object result = failsafe.invoke(
                List.of(ServiceInstance.of("h1", 1)),
                new FixedInvocation(),
                (target, inv) -> {
                    throw new IllegalStateException("dead node");
                });
        assertNull(result);
    }

    @Test
    void forkingReturnsFastestWinner() throws Throwable {
        ForkingClusterInvoker forking = new ForkingClusterInvoker();
        CountDownLatch slowStarted = new CountDownLatch(1);
        long start = System.nanoTime();
        Object result = forking.invoke(
                List.of(ServiceInstance.of("slow", 1), ServiceInstance.of("fast", 2)),
                new FixedInvocation(),
                (target, inv) -> {
                    if (target.instanceId().equals("slow:1")) {
                        slowStarted.countDown();
                        Thread.sleep(5000);
                        return "slow";
                    }
                    return "fast";
                });
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
        assertEquals("fast", result);
        assertTrue(elapsedMillis < 1000, "fast fork should win, took " + elapsedMillis + "ms");
    }

    @Test
    void forkingFailsWhenAllForksFail() {
        ForkingClusterInvoker forking = new ForkingClusterInvoker();
        assertThrows(Throwable.class, () -> forking.invoke(
                List.of(ServiceInstance.of("h1", 1), ServiceInstance.of("h2", 2)),
                new FixedInvocation(),
                (target, inv) -> {
                    throw new RuntimeException("all dead");
                }));
    }

    @Test
    void emptyCandidatesFails() {
        assertThrows(XrpcFrameworkException.class, () ->
                new ForkingClusterInvoker().invoke(List.of(), new FixedInvocation(), (t, i) -> null));
    }
}
