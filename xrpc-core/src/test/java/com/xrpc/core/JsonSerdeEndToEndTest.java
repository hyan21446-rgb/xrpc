package com.xrpc.core;

import com.xrpc.core.config.ReferenceConfig;
import com.xrpc.core.config.XrpcSettings;
import com.xrpc.registry.memory.InMemoryDynamicConfig;
import com.xrpc.registry.memory.InMemoryRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * End-to-end over the JSON serde: proves the Serialization SPI opening really
 * is pluggable - a second implementation runs through the whole stack
 * (proxy -> filter chain -> framing -> dispatch) with zero kernel changes.
 */
class JsonSerdeEndToEndTest {

    public static class Order implements java.io.Serializable {
        private String id;
        private long amount;

        public Order() {
        }

        public Order(String id, long amount) {
            this.id = id;
            this.amount = amount;
        }

        public String getId() {
            return id;
        }

        public long getAmount() {
            return amount;
        }
    }

    interface BookService {
        String book(String sku, Order order);
    }

    static class BookServiceImpl implements BookService {
        @Override
        public String book(String sku, Order order) {
            return "booked:" + sku + "/" + order.getId() + "/" + order.getAmount();
        }
    }

    @Test
    void jsonSerdeServesRealCalls() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).serialization("json").build(),
                new InMemoryRegistry(), config);
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).serialization("json").build(),
                     new InMemoryRegistry(), config)) {
            provider.export(BookService.class, new BookServiceImpl(), "", "1.0.0");
            BookService ref = consumer.refer(BookService.class, ReferenceConfig.create());
            assertEquals("booked:sku-7/O-42/9900",
                    ref.book("sku-7", new Order("O-42", 9900L)));
        }
    }

    /** header serdeId negotiation: provider decodes with JSON, consumer with Hessian. */
    @Test
    void heterogeneousSerdesNegotiatePerCall() throws Exception {
        InMemoryDynamicConfig config = new InMemoryDynamicConfig();
        try (XrpcBootstrap provider = XrpcBootstrap.start(
                XrpcSettings.builder().serverPort(0).serialization("json").build(),
                new InMemoryRegistry(), config);
             XrpcBootstrap consumer = XrpcBootstrap.start(
                     XrpcSettings.builder().serverPort(0).serialization("hessian").build(),
                     new InMemoryRegistry(), config)) {
            provider.export(BookService.class, new BookServiceImpl(), "", "1.0.0");
            BookService ref = consumer.refer(BookService.class, ReferenceConfig.create());
            assertEquals("booked:sku-7/O-42/9900",
                    ref.book("sku-7", new Order("O-42", 9900L)));
        }
    }
}
