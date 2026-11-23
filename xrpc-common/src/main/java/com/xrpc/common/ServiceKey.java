package com.xrpc.common;

/**
 * Service key algebra: {@code group/interface:version}; the {@code group/}
 * prefix is omitted when the group is empty. Used as the registry unit and the
 * {@code ServiceRepository} lookup key.
 */
public final class ServiceKey {

    private ServiceKey() {
    }

    public static String build(String group, String serviceName, String version) {
        StringBuilder sb = new StringBuilder(serviceName.length() + 32);
        if (group != null && !group.isEmpty()) {
            sb.append(group).append('/');
        }
        sb.append(serviceName);
        sb.append(':').append(version == null ? "" : version);
        return sb.toString();
    }
}
