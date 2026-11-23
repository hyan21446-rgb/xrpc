package com.xrpc.admin.rule;

/**
 * Governance rule read/write against the dynamic config center. Hot-updated
 * end to end: publish here, services pick the change up via their listeners.
 *
 * <p>Nacos only in this version (zookeeper deployments keep rules elsewhere;
 * publish support for zk is a follow-up).
 */
public interface RuleStore extends AutoCloseable {

    String get(String dataId);

    void publish(String dataId, String content);

    @Override
    void close();
}
