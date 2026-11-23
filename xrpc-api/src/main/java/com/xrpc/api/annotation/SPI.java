package com.xrpc.api.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an SPI extension-point interface. Implementations are discovered via
 * {@code META-INF/services/} (JDK ServiceLoader) and indexed by name.
 *
 * <p>Extension points are part of the compatibility promise; adding new ones is
 * always an additive, non-breaking change.
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface SPI {

    /** Default implementation name, resolved when no explicit configuration exists. */
    String value() default "";
}
