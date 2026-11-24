package com.xrpc.spring.boot;

import com.xrpc.api.annotation.XrpcReference;
import com.xrpc.api.annotation.XrpcService;
import com.xrpc.core.XrpcBootstrap;
import com.xrpc.core.config.ReferenceConfig;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;

import java.lang.reflect.Field;

/**
 * Exposes beans annotated {@code @XrpcService} and injects proxies into fields
 * annotated {@code @XrpcReference}.
 */
public class XrpcAnnotationBeanPostProcessor implements BeanPostProcessor {

    private final XrpcBootstrap bootstrap;

    public XrpcAnnotationBeanPostProcessor(XrpcBootstrap bootstrap) {
        this.bootstrap = bootstrap;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        if (bean.getClass().isAnnotationPresent(XrpcService.class)) {
            bootstrap.export(bean);
        }
        return bean;
    }

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
        for (Class<?> type = bean.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                XrpcReference reference = field.getAnnotation(XrpcReference.class);
                if (reference == null) {
                    continue;
                }
                Class<?> iface = reference.interfaceClass() != void.class
                        ? reference.interfaceClass() : field.getType();
                if (!iface.isInterface()) {
                    throw new IllegalStateException("@XrpcReference field " + field.getName()
                            + " must be an interface type");
                }
                ReferenceConfig config = ReferenceConfig.create()
                        .group(reference.group())
                        .version(reference.version())
                        .timeoutMillis(reference.timeout())
                        .retries(reference.retries())
                        .loadBalance(reference.loadBalance())
                        .cluster(reference.cluster())
                        .url(reference.url())
                        .serviceName(reference.serviceName());
                Object proxy = bootstrap.refer(iface, config);
                try {
                    field.setAccessible(true);
                    field.set(bean, proxy);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException("failed to inject @XrpcReference " + field.getName(), e);
                }
            }
        }
        return bean;
    }
}
