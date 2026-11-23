package com.xrpc.test.demo;

/**
 * Demo service interface shared by provider and consumer processes.
 */
public interface EchoService {

    String echo(String msg);
}
