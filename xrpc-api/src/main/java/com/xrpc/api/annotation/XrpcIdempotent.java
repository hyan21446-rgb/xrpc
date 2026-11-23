package com.xrpc.api.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a service method as idempotent. Only idempotent methods are eligible for
 * retrying on {@code XrpcTimeoutException}, because a timed-out call may already
 * have been executed: timeout is NOT failure.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface XrpcIdempotent {
}
