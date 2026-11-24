package com.xrpc.cluster.router;

import com.xrpc.api.annotation.SPI;
import com.xrpc.api.common.ServiceInstance;
import com.xrpc.api.extension.Router;
import com.xrpc.api.invocation.Invocation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Condition router with a deliberately small rule grammar:
 *
 * <pre>
 * # comment lines and blank lines ignored
 * when-clause =&gt; then-clause
 * </pre>
 *
 * when-clause: {@code &}-joined atoms {@code method=X}, {@code argsN=X},
 * {@code tag=X} (all must match; empty when = always match).
 * then-clause: {@code host=A,B} / {@code port=A,B} keep-only (whitelist), or
 * {@code host!=A,B} / {@code port!=A,B} drop (blacklist).
 *
 * Multiple rules apply in order, each further narrowing the list.
 */
@SPI("condition")
public class ConditionRouter implements Router {

    private record Atom(String type, String index, String value) {
    }

    private record Action(String field, boolean negate, List<String> values) {
    }

    private final List<Rule> rules;

    private record Rule(List<Atom> when, Action then) {
    }

    /** SPI-compliant no-arg constructor (rules are injected later via parse). */
    public ConditionRouter() {
        this("");
    }

    public ConditionRouter(String ruleText) {
        this.rules = parse(ruleText == null ? "" : ruleText);
    }

    @Override
    public List<ServiceInstance> route(List<ServiceInstance> instances, Invocation invocation) {
        List<ServiceInstance> result = instances;
        for (Rule rule : rules) {
            if (matches(rule.when(), invocation)) {
                result = apply(rule.then(), result);
            }
        }
        return result;
    }

    private boolean matches(List<Atom> when, Invocation inv) {
        for (Atom atom : when) {
            String actual = switch (atom.type()) {
                case "method" -> inv.methodName();
                case "tag" -> inv.attachments().get("xrpc.tag");
                case "args" -> {
                    Object[] args = inv.arguments();
                    int i = Integer.parseInt(atom.index());
                    yield args != null && i < args.length && args[i] != null ? args[i].toString() : null;
                }
                default -> null;
            };
            if (actual == null || !actual.equals(atom.value())) {
                return false;
            }
        }
        return true;
    }

    private List<ServiceInstance> apply(Action action, List<ServiceInstance> instances) {
        return instances.stream()
                .filter(instance -> action.values().contains(fieldValue(action.field(), instance)) != action.negate())
                .collect(Collectors.toList());
    }

    private String fieldValue(String field, ServiceInstance instance) {
        return switch (field) {
            case "host" -> instance.host();
            case "port" -> String.valueOf(instance.port());
            default -> null;
        };
    }

    static List<Rule> parse(String text) {
        List<Rule> parsed = new ArrayList<>();
        for (String rawLine : text.split("\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int arrow = line.indexOf("=>");
            if (arrow < 0) {
                throw new IllegalArgumentException("router rule missing '=>': " + line);
            }
            String whenPart = line.substring(0, arrow).trim();
            String thenPart = line.substring(arrow + 2).trim();
            List<Atom> when = whenPart.isEmpty() ? List.of() : parseWhen(whenPart);
            Action then = parseThen(thenPart);
            parsed.add(new Rule(when, then));
        }
        return List.copyOf(parsed);
    }

    private static List<Atom> parseWhen(String whenPart) {
        return Arrays.stream(whenPart.split("&"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(token -> {
                    int eq = token.indexOf('=');
                    if (eq <= 0) {
                        throw new IllegalArgumentException("bad when atom: " + token);
                    }
                    String key = token.substring(0, eq);
                    String value = token.substring(eq + 1);
                    if (key.startsWith("args")) {
                        return new Atom("args", key.substring(4), value);
                    }
                    if (key.equals("method") || key.equals("tag")) {
                        return new Atom(key, "", value);
                    }
                    throw new IllegalArgumentException("unsupported when key '" + key + "' (method|argsN|tag)");
                })
                .toList();
    }

    private static Action parseThen(String thenPart) {
        boolean negate = thenPart.contains("!=");
        int sep = negate ? thenPart.indexOf("!=") : thenPart.indexOf('=');
        if (sep <= 0) {
            throw new IllegalArgumentException("bad then clause: " + thenPart);
        }
        String field = thenPart.substring(0, sep).trim();
        if (!field.equals("host") && !field.equals("port")) {
            throw new IllegalArgumentException("unsupported then field '" + field + "' (host|port)");
        }
        String values = thenPart.substring(sep + (negate ? 2 : 1)).trim();
        List<String> list = Arrays.stream(values.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        if (list.isEmpty()) {
            throw new IllegalArgumentException("empty value list: " + thenPart);
        }
        return new Action(field, negate, list);
    }
}
