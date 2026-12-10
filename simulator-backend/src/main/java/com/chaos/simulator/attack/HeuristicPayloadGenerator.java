package com.chaos.simulator.attack;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import com.chaos.simulator.domain.FocusMode;
import com.chaos.simulator.openapi.EndpointSpec;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Deterministic payload generator used when no LLM is available. It reads each endpoint's
 * JSON Schema, builds a valid baseline body, then applies classic fuzzing mutations.
 */
@Component
public class HeuristicPayloadGenerator {

    private static final String SOURCE = "[heuristic] ";
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final ObjectMapper mapper = new ObjectMapper();

    public List<AttackPayload> generate(List<EndpointSpec> endpoints, FocusMode focusMode, int count) {
        List<AttackPayload> catalog = new ArrayList<>();
        for (EndpointSpec endpoint : endpoints) {
            catalog.addAll(mutationsFor(endpoint, focusMode));
        }
        if (catalog.isEmpty()) {
            return List.of();
        }
        // Round-robin across endpoints' mutation lists so one endpoint doesn't take all slots.
        List<AttackPayload> result = new ArrayList<>(count);
        for (int i = 0; result.size() < count; i++) {
            result.add(catalog.get(i % catalog.size()));
        }
        return List.copyOf(result);
    }

    private List<AttackPayload> mutationsFor(EndpointSpec e, FocusMode mode) {
        List<AttackPayload> out = new ArrayList<>();
        if (e.schemaJson() == null) {
            String path = e.path();
            boolean hasPathVar = path.contains("{");
            if (hasPathVar) {
                if (mode != FocusMode.EDGE_CASE_PAYLOADS) {
                    out.add(p(fill(path, AttackPayload.UNIQUE_ID_TOKEN), e, null, "HIGH_CARDINALITY_ID",
                            "Unique ids on every request miss caches and stress lookups."));
                }
                if (mode != FocusMode.TRAFFIC_BURST) {
                    out.add(p(fill(path, "x".repeat(4000)), e, null, "OVERSIZED_PATH_VARIABLE",
                            "A 4,000-character path variable probes URL length and lookup handling."));
                    out.add(p(fill(path, "..%2F..%2Fetc%2Fpasswd"), e, null, "PATH_TRAVERSAL",
                            "Encoded traversal sequences check that ids are treated as opaque values."));
                }
            } else {
                out.add(p(path, e, null, "BASELINE_" + e.method(), "Plain request to measure normal behaviour under load."));
            }
            return out;
        }

        ObjectNode schema = readSchema(e.schemaJson());
        ObjectNode valid = (ObjectNode) sample(schema, "");

        switch (mode) {
            case TRAFFIC_BURST -> out.add(p(e, json(valid), "VALID_UNIQUE_BURST",
                    "Valid bodies with unique ids reach the slowest code path; a burst saturates blocking threads."));
            case MEMORY_STRESS -> {
                out.add(p(e, json(withTopLevelStrings(valid, s -> s.contains(AttackPayload.UNIQUE_ID_TOKEN) ? s : "m".repeat(50_000))),
                        "LARGE_PAYLOAD_UNIQUE_ID", "50 KB strings under unique ids grow any unbounded cache quickly."));
                out.add(p(e, json(withHugeArrays(valid, 1000)), "HUGE_ARRAY",
                        "Arrays of 1,000 elements multiply retained memory per request."));
                out.add(p(e, json(valid), "HIGH_CARDINALITY_ID", "Every request introduces a new key."));
            }
            case EDGE_CASE_PAYLOADS -> out.addAll(edgeCases(e, valid));
            case MIXED -> {
                out.addAll(edgeCases(e, valid));
                out.add(p(e, json(withTopLevelStrings(valid, s -> s.contains(AttackPayload.UNIQUE_ID_TOKEN) ? s : "m".repeat(50_000))),
                        "LARGE_PAYLOAD_UNIQUE_ID", "Large bodies under unique ids grow unbounded caches."));
                out.add(p(e, json(valid), "VALID_UNIQUE_BURST", "Valid traffic exercises the slow path under concurrency."));
            }
        }
        return out;
    }

    private List<AttackPayload> edgeCases(EndpointSpec e, ObjectNode valid) {
        List<AttackPayload> out = new ArrayList<>();
        out.add(p(e, "{}", "MISSING_FIELDS", "An empty object drops every field the handler may dereference."));
        out.add(p(e, json(withAllNulls(valid)), "NULL_VALUES", "Explicit nulls reach code that assumes non-null values."));
        out.add(p(e, json(withTopLevelStrings(valid, s -> "s".repeat(10_000))), "OVERSIZED_STRING",
                "10,000-character strings test length limits."));
        out.add(p(e, json(withNumbers(valid, NODES.numberNode(-1L), NODES.numberNode(Long.MAX_VALUE))), "EXTREME_NUMBERS",
                "Negative and Long.MAX_VALUE numbers test range validation and overflow."));
        out.add(p(e, json(withNumbersAsText(valid)), "WRONG_TYPES", "Strings where numbers are expected test deserialization errors."));
        out.add(p(e, "{\"truncated\": ", "MALFORMED_JSON", "Truncated JSON must yield 400, not 500."));
        return out;
    }

    // ---- schema sampling ------------------------------------------------------------------

    private JsonNode sample(JsonNode schema, String propertyName) {
        String type = typeOf(schema);
        return switch (type) {
            case "object" -> {
                ObjectNode obj = NODES.objectNode();
                JsonNode props = schema.path("properties");
                for (Iterator<Map.Entry<String, JsonNode>> it = props.fields(); it.hasNext(); ) {
                    Map.Entry<String, JsonNode> field = it.next();
                    obj.set(field.getKey(), sample(field.getValue(), field.getKey()));
                }
                yield obj;
            }
            case "array" -> NODES.arrayNode().add(sample(schema.path("items"), propertyName));
            case "integer" -> NODES.numberNode(1);
            case "number" -> NODES.numberNode(9.99);
            case "boolean" -> NODES.booleanNode(true);
            default -> NODES.textNode(isIdField(propertyName) ? AttackPayload.UNIQUE_ID_TOKEN
                    : propertyName.toLowerCase(Locale.ROOT).contains("email") ? "chaos@example.com" : "sample");
        };
    }

    /** Handles both OpenAPI 3.0 ("type": "string") and 3.1 ("type": ["string", "null"]). */
    private static String typeOf(JsonNode schema) {
        JsonNode type = schema.path("type");
        if (type.isArray()) {
            for (JsonNode t : type) {
                if (!"null".equals(t.asText())) {
                    return t.asText();
                }
            }
        }
        if (type.isTextual()) {
            return type.asText();
        }
        return schema.has("properties") ? "object" : "string";
    }

    private static boolean isIdField(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.equals("id") || n.endsWith("id");
    }

    // ---- mutations (each returns a modified deep copy) -------------------------------------

    private static ObjectNode withTopLevelStrings(ObjectNode valid, Function<String, String> change) {
        ObjectNode copy = valid.deepCopy();
        copy.fields().forEachRemaining(f -> {
            if (f.getValue().isTextual()) {
                f.setValue(NODES.textNode(change.apply(f.getValue().asText())));
            }
        });
        return copy;
    }

    private static ObjectNode withAllNulls(ObjectNode valid) {
        ObjectNode copy = valid.deepCopy();
        copy.fieldNames().forEachRemaining(name -> copy.set(name, NODES.nullNode()));
        return copy;
    }

    private static ObjectNode withNumbers(ObjectNode valid, JsonNode topLevel, JsonNode nested) {
        ObjectNode copy = valid.deepCopy();
        replaceNumbers(copy, topLevel, nested, true);
        return copy;
    }

    private static void replaceNumbers(JsonNode node, JsonNode topLevel, JsonNode nested, boolean top) {
        if (node instanceof ObjectNode obj) {
            obj.fields().forEachRemaining(f -> {
                if (f.getValue().isNumber()) {
                    f.setValue(top ? topLevel : nested);
                } else {
                    replaceNumbers(f.getValue(), topLevel, nested, false);
                }
            });
        } else if (node instanceof ArrayNode arr) {
            arr.forEach(child -> replaceNumbers(child, topLevel, nested, false));
        }
    }

    private static ObjectNode withNumbersAsText(ObjectNode valid) {
        ObjectNode copy = valid.deepCopy();
        copy.fields().forEachRemaining(f -> {
            if (f.getValue().isNumber()) {
                f.setValue(NODES.textNode("not-a-number"));
            }
        });
        return copy;
    }

    private static ObjectNode withHugeArrays(ObjectNode valid, int size) {
        ObjectNode copy = valid.deepCopy();
        copy.fields().forEachRemaining(f -> {
            if (f.getValue() instanceof ArrayNode arr && !arr.isEmpty()) {
                ArrayNode big = NODES.arrayNode();
                for (int i = 0; i < size; i++) {
                    big.add(arr.get(0).deepCopy());
                }
                f.setValue(big);
            }
        });
        return copy;
    }

    // ---- helpers ---------------------------------------------------------------------------

    private ObjectNode readSchema(String schemaJson) {
        try {
            JsonNode node = mapper.readTree(schemaJson);
            return node instanceof ObjectNode obj ? obj : NODES.objectNode();
        } catch (JsonProcessingException ex) {
            return NODES.objectNode();
        }
    }

    private String json(JsonNode node) {
        try {
            return mapper.writeValueAsString(node);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String fill(String template, String value) {
        return template.replaceAll("\\{[^/]+}", java.util.regex.Matcher.quoteReplacement(value));
    }

    private static AttackPayload p(EndpointSpec e, String body, String category, String reasoning) {
        return new AttackPayload(e.path(), e.method(), body, category, SOURCE + reasoning);
    }

    private static AttackPayload p(String path, EndpointSpec e, String body, String category, String reasoning) {
        return new AttackPayload(path, e.method(), body, category, SOURCE + reasoning);
    }
}
