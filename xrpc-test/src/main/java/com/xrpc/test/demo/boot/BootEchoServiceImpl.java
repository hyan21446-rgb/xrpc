package com.xrpc.test.demo.boot;

import com.xrpc.api.annotation.XrpcService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@XrpcService(version = "1.0.0")
public class BootEchoServiceImpl implements BootEchoService {

    private static final Logger log = LoggerFactory.getLogger(BootEchoServiceImpl.class);

    /** Stamped into echo replies so routing decisions are visible in consumer logs. */
    @org.springframework.beans.factory.annotation.Value("${xrpc.port:0}")
    private int rpcPort;

    @Override
    public String echo(String msg) {
        log.info("provider handling echo({})", msg);
        return "echo:" + msg + "@" + rpcPort;
    }

    @Override
    public String risky(String msg) {
        throw new IllegalArgumentException("intentional biz failure for: " + msg);
    }
}
