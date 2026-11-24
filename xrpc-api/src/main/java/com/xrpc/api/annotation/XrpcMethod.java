package com.xrpc.api.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Method-level configuration - the finest grain of the
 * method-level &gt; interface-level &gt; application-level precedence chain.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface XrpcMethod {

    /** Timeout in ms for this method; -1 = unset. */
    long timeout() default -1;

    /** Failover retries for this method; -1 = unset. */
    int retries() default -1;

    /** LoadBalance SPI name override; empty = unset. */
    String loadBalance() default "";

    /** Fire-and-forget: method must return void; no response, no retries. */
    boolean oneway() default false;
}
