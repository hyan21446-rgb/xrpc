package com.xrpc.api.generic;

/**
 * Interface-free invocation: call a service by method name and parameter type
 * names, with arguments and results represented as maps/lists/scalars. The
 * provider converts generic arguments into real POJOs and generalizes the
 * result back, so consumers need no shared interface classes.
 */
public interface GenericService {

    /**
     * @param method         target method name
     * @param parameterTypes fully-qualified parameter type names (aligned with args)
     * @param args           arguments as maps/lists/scalars
     * @return result as a map/list/scalar (or null for void)
     */
    Object $invoke(String method, String[] parameterTypes, Object[] args);
}
