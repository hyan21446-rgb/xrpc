package com.xrpc.test.demo.bench;

import com.xrpc.api.annotation.XrpcMethod;

import java.util.concurrent.CompletableFuture;

/** Service under test: empty-body methods isolate framework overhead. */
public interface BenchService {

    String echo(String payload);

    byte[] roundtrip(byte[] data);

    CompletableFuture<String> echoAsync(String payload);

    @XrpcMethod(oneway = true)
    void fire(String payload);

    /** Simulates a business call that waits on IO (DB / downstream). */
    String slow(String payload);
}
