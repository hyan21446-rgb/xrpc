package com.xrpc.test.demo.boot;

/**
 * Spring Boot demo service: normal call + business exception semantics.
 */
public interface BootEchoService {

    String echo(String msg);

    /** Always throws: shows XrpcBizException propagation (never retried). */
    String risky(String msg);
}
