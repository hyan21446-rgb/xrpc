package com.xrpc.api.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Exposes the annotated class as an xrpc service implementation (provider side).
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface XrpcService {

    /** Service interface; {@code void.class} means "infer from implemented interfaces". */
    Class<?> interfaceClass() default void.class;

    String group() default "";

    String version() default "";

    /** Method-level timeout not applicable here; default timeout for all methods, in ms. -1 = unset. */
    int timeout() default -1;
}
