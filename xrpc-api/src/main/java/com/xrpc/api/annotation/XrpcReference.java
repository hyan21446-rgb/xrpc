package com.xrpc.api.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Injects a remote reference proxy for the annotated field (consumer side).
 */
@Documented
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface XrpcReference {

    /** Service interface; {@code void.class} means "infer from field type". */
    Class<?> interfaceClass() default void.class;

    String group() default "";

    String version() default "";

    /** Timeout in ms; -1 = unset (falls through to interface-level, then application-level). */
    int timeout() default -1;

    /** Failover retries; -1 = unset (uses global default). */
    int retries() default -1;

    /** LoadBalance SPI name override; empty = default. */
    String loadBalance() default "";

    /** ClusterInvoker (fault tolerance) SPI name override; empty = default. */
    String cluster() default "";

    /**
     * Point-to-point direct connect (e.g. {@code 10.1.1.1:20880}), bypassing the registry.
     * Useful for debugging and for running without a registry.
     */
    String url() default "";

    /** Real service interface for generic calls (when interfaceClass=GenericService). */
    String serviceName() default "";
}
