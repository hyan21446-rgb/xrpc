package com.xrpc.mesh;

import com.xrpc.api.context.RpcContext;
import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryRegistry;
import com.xrpc.remoting.server.XrpcServer;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Mesh consumer -> sidecar -> real provider, with tag routing in the sidecar. */
class SidecarRoutingTest {

    interface MeshService {
        String who();
    }

    static class MeshServiceImpl implements MeshService {
        private final AtomicInteger port;

        MeshServiceImpl(AtomicInteger port) {
            this.port = port;
        }

        @Override
        public String who() {
            String tag = RpcContext.getContext().getAttachment("xrpc.tag");
            return "provider@" + port.get() + " tag=" + tag;
        }
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @Test
    void meshCallsGoThroughSidecarAndKeepTagRouting() throws Exception {
        InMemoryRegistry registry = new InMemoryRegistry();
        AtomicInteger stdPort = new AtomicInteger();
        AtomicInteger grayPort = new AtomicInteger();
        int sidecarPort = freePort();
        try (XrpcBootstrap standard = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).build(), registry);
             XrpcBootstrap gray = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).tags("gray").build(), registry);
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).meshEnabled(true)
                             .meshSidecar("127.0.0.1:" + sidecarPort).build(), registry)) {
            standard.export(MeshService.class, new MeshServiceImpl(stdPort), "", "1.0.0");
            stdPort.set(standard.port());
            gray.export(MeshService.class, new MeshServiceImpl(grayPort), "", "1.0.0");
            grayPort.set(gray.port());

            SidecarHandler handler = new SidecarHandler(registry);
            XrpcServer sidecar = new XrpcServer(sidecarPort, handler);
            sidecar.start();
            try {
                MeshService ref = consumer.refer(MeshService.class, ReferenceConfig.create());
                String plain = ref.who();
                assertTrue(plain.contains("@" + stdPort.get()),
                        "untagged call should reach standard provider: " + plain);

                RpcContext.getContext().setAttachment("xrpc.tag", "gray");
                String tagged;
                try {
                    tagged = ref.who();
                } finally {
                    RpcContext.getContext().removeContext();
                }
                assertTrue(tagged.contains("@" + grayPort.get()),
                        "tagged call should reach gray provider via sidecar: " + tagged);
                assertTrue(handler.forwarded() >= 2);
            } finally {
                handler.close();
                sidecar.close();
            }
        }
    }
}
