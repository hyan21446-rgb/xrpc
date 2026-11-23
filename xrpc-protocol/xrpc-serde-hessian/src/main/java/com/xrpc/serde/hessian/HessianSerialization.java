package com.xrpc.serde.hessian;

import com.caucho.hessian.io.Hessian2Input;
import com.caucho.hessian.io.Hessian2Output;
import com.xrpc.api.extension.Serialization;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * Hessian2 serialization: Java-native, schema-free, tolerant of POJO field
 * evolution. Default wire serde (header id = 1).
 */
public class HessianSerialization implements Serialization {

    @Override
    public byte id() {
        return 1;
    }

    @Override
    public String name() {
        return "hessian";
    }

    @Override
    public byte[] serialize(Object obj) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(256);
        Hessian2Output out = new Hessian2Output(bos);
        try {
            out.writeObject(obj);
            out.flush();
        } finally {
            out.close();
        }
        return bos.toByteArray();
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T deserialize(byte[] data, Class<T> type) throws IOException {
        Hessian2Input in = new Hessian2Input(new ByteArrayInputStream(data));
        try {
            Object obj = in.readObject();
            if (obj == null) {
                return null;
            }
            if (!type.isInstance(obj)) {
                throw new IOException("deserialized " + obj.getClass().getName()
                        + " is not assignable to " + type.getName());
            }
            return (T) obj;
        } finally {
            in.close();
        }
    }
}
