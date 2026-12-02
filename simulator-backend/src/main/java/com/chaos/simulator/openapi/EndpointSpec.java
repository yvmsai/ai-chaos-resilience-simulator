package com.chaos.simulator.openapi;

/**
 * One attackable operation discovered from a target's OpenAPI document.
 *
 * @param path       URL template, e.g. {@code /api/orders/{id}}
 * @param method     upper-case HTTP verb, e.g. {@code POST}
 * @param schemaJson fully resolved JSON Schema of the request body (all {@code $ref}s
 *                   inlined), or {@code null} when the operation takes no body
 */
public record EndpointSpec(String path, String method, String schemaJson) {
}
