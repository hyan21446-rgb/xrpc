package com.xrpc.common.protocol;

import java.io.Serializable;
import java.util.Map;

/**
 * REQUEST body model. Serialized as a whole by the {@code Serialization} SPI;
 * kept a Hessian-friendly POJO (public no-arg constructor, getters/setters).
 */
public class XrpcRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    private String serviceName;
    private String group;
    private String version;
    private String methodName;
    private String[] parameterTypes;
    private Object[] arguments;
    private Map<String, String> attachments;

    public String getServiceName() {
        return serviceName;
    }

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    public String getGroup() {
        return group;
    }

    public void setGroup(String group) {
        this.group = group;
    }

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public String getMethodName() {
        return methodName;
    }

    public void setMethodName(String methodName) {
        this.methodName = methodName;
    }

    public String[] getParameterTypes() {
        return parameterTypes;
    }

    public void setParameterTypes(String[] parameterTypes) {
        this.parameterTypes = parameterTypes;
    }

    public Object[] getArguments() {
        return arguments;
    }

    public void setArguments(Object[] arguments) {
        this.arguments = arguments;
    }

    public Map<String, String> getAttachments() {
        return attachments;
    }

    public void setAttachments(Map<String, String> attachments) {
        this.attachments = attachments;
    }

    @Override
    public String toString() {
        return "XrpcRequest{" + serviceName + '.' + methodName + '}';
    }
}
