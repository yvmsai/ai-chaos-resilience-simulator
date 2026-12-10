package com.chaos.simulator.attack;

/**
 * One adversarial request the Attacker agent wants fired at the target.
 *
 * <p>Spring AI's BeanOutputConverter derives a JSON Schema from these record components,
 * sends it to the model, then Jackson builds instances through the canonical constructor.
 *
 * @param endpoint       concrete path with path variables filled in, e.g. {@code /api/orders/abc};
 *                       may contain {@code {{UNIQUE_ID}}}, replaced with a fresh UUID per request
 * @param method         HTTP verb, e.g. {@code POST}
 * @param jsonBody       raw request body (may be deliberately malformed), or null for no body;
 *                       may contain {@code {{UNIQUE_ID}}}
 * @param attackCategory short label such as MISSING_FIELDS, OVERSIZED_STRING, HIGH_CARDINALITY_ID
 * @param reasoning      why this payload is expected to hurt the target
 */
public record AttackPayload(
        String endpoint,
        String method,
        String jsonBody,
        String attackCategory,
        String reasoning
) {

    /** Placeholder the load runner swaps for a random UUID on every request. */
    public static final String UNIQUE_ID_TOKEN = "{{UNIQUE_ID}}";
}
