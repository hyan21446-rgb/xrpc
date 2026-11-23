package com.xrpc.cluster.router;

import com.xrpc.api.XrpcConstants;
import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Router;
import com.xrpc.api.invocation.Invocation;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Tag (gray-release) routing driven by the {@code xrpc.tag} attachment:
 *
 * <ul>
 *   <li>tagged request: prefer instances whose {@code tags} metadata contains
 *       the tag; fall back to all when none match (misconfiguration must not
 *       black-hole the service)</li>
 *   <li>untagged request: instances declared with {@code tags} metadata are
 *       reserved for tagged traffic and excluded, unless that empties the list</li>
 * </ul>
 */
@SPI("tag")
public class TagRouter implements Router {

    public static final String TAGS_META_KEY = "tags";

    @Override
    public List<ServiceInstance> route(List<ServiceInstance> instances, Invocation invocation) {
        String requested = invocation.attachments().get(XrpcConstants.ATTACHMENT_KEY_TAG);
        if (requested != null && !requested.isEmpty()) {
            List<ServiceInstance> matching = instances.stream()
                    .filter(i -> hasTag(i, requested))
                    .collect(Collectors.toList());
            return matching.isEmpty() ? instances : matching;
        }
        List<ServiceInstance> untagged = instances.stream()
                .filter(i -> !declaresTags(i))
                .collect(Collectors.toList());
        return untagged.isEmpty() ? instances : untagged;
    }

    private boolean hasTag(ServiceInstance instance, String tag) {
        String tags = instance.metadata().get(TAGS_META_KEY);
        return tags != null && Arrays.stream(tags.split(","))
                .map(String::trim)
                .anyMatch(tag::equals);
    }

    private boolean declaresTags(ServiceInstance instance) {
        String tags = instance.metadata().get(TAGS_META_KEY);
        return tags != null && !tags.isBlank();
    }
}
