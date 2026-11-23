package com.xrpc.core.snapshot;

import com.xrpc.api.common.ServiceInstance;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Last-known address list on local disk, one file per serviceKey under
 * {@code ~/.xrpc/snapshot/}. Written on every registry push (atomic
 * move-and-replace); read when a fresh subscribe fails. Format is deliberately
 * plain text so ops can inspect it:
 *
 * <pre>
 * host:port|instanceId|k=v,k=v
 * </pre>
 */
public final class DirectorySnapshotStore {

    private final Path dir;

    public DirectorySnapshotStore() {
        this(Path.of(System.getProperty("user.home"), ".xrpc", "snapshot"));
    }

    public DirectorySnapshotStore(Path dir) {
        this.dir = dir;
    }

    public void save(String serviceKey, List<ServiceInstance> instances) {
        try {
            Files.createDirectories(dir);
            Path target = file(serviceKey);
            Path tmp = dir.resolve(target.getFileName() + ".tmp");
            List<String> lines = instances.stream().map(DirectorySnapshotStore::encode).toList();
            Files.write(tmp, lines, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // snapshots are best-effort resilience, never a hard dependency
        }
    }

    /** Returns the snapshot or null when absent/unreadable. */
    public List<ServiceInstance> load(String serviceKey) {
        Path file = file(serviceKey);
        if (!Files.isReadable(file)) {
            return null;
        }
        try {
            List<ServiceInstance> parsed = Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty())
                    .map(DirectorySnapshotStore::decode)
                    .collect(Collectors.toList());
            return parsed.isEmpty() ? null : parsed;
        } catch (Exception e) {
            return null;
        }
    }

    private Path file(String serviceKey) {
        String safeName = serviceKey.replaceAll("[^A-Za-z0-9:._-]", "_") + ".snapshot";
        return dir.resolve(safeName);
    }

    private static String encode(ServiceInstance instance) {
        String meta = instance.metadata() == null ? "" : instance.metadata().entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining(","));
        return instance.host() + ":" + instance.port() + "|" + instance.instanceId() + "|" + meta;
    }

    private static ServiceInstance decode(String line) {
        String[] parts = line.split("\\|", 3);
        String[] hostPort = parts[0].split(":");
        Map<String, String> meta = new LinkedHashMap<>();
        if (parts.length == 3 && !parts[2].isEmpty()) {
            for (String kv : parts[2].split(",")) {
                String[] pair = kv.split("=", 2);
                if (pair.length == 2) {
                    meta.put(pair[0], pair[1]);
                }
            }
        }
        return new ServiceInstance(parts.length > 1 ? parts[1] : hostPort[0] + ":" + hostPort[1],
                hostPort[0], Integer.parseInt(hostPort[1]), meta);
    }
}
