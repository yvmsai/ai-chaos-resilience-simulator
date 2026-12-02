package com.chaos.simulator.openapi;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.chaos.simulator.config.SimulatorProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.swagger.v3.core.util.Json;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import lombok.extern.slf4j.Slf4j;

/**
 * Turns a target's live OpenAPI document into a flat list of {@link EndpointSpec}s that
 * the Attacker agent can reason about.
 */
@Slf4j
@Service
public class OpenApiParserService {

    private static final List<String> METHOD_ORDER = List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "TRACE");

    private final RestClient restClient;

    public OpenApiParserService(RestClient.Builder builder, SimulatorProperties properties) {
        // Explicit timeouts: a hung target must not hang the simulator. (OpenAPIV3Parser's
        // own readLocation(url) uses a bare URLConnection with no timeouts at all.)
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.openapi().connectTimeout());
        factory.setReadTimeout(properties.openapi().readTimeout());
        this.restClient = builder.requestFactory(factory).build();
    }

    /** Downloads the spec at {@code openApiUrl} and extracts every operation. */
    public List<EndpointSpec> fetchEndpoints(String openApiUrl) {
        String specJson;
        try {
            specJson = restClient.get().uri(openApiUrl).retrieve().body(String.class);
        } catch (RestClientException e) {
            throw new OpenApiParseException("Could not fetch OpenAPI document from " + openApiUrl + ": " + e.getMessage(), e);
        }
        if (specJson == null || specJson.isBlank()) {
            throw new OpenApiParseException("OpenAPI document at " + openApiUrl + " is empty");
        }
        return parse(specJson);
    }

    /** Parses raw OpenAPI 3.x JSON or YAML text into endpoint specs. */
    public List<EndpointSpec> parse(String specText) {
        ParseOptions options = new ParseOptions();
        options.setResolve(true);      // resolve $refs ...
        options.setResolveFully(true); // ... and inline them recursively, so schemas are self-contained

        SwaggerParseResult result = new OpenAPIV3Parser().readContents(specText, null, options);
        OpenAPI openApi = result.getOpenAPI();
        if (openApi == null) {
            // The parser reports problems as messages instead of throwing.
            throw new OpenApiParseException("Not a valid OpenAPI 3 document: " + result.getMessages());
        }
        if (result.getMessages() != null && !result.getMessages().isEmpty()) {
            log.warn("OpenAPI document parsed with warnings: {}", result.getMessages());
        }
        if (openApi.getPaths() == null) {
            return List.of();
        }

        // OpenAPI 3.1 schemas are full JSON Schema (e.g. "type": ["string","null"]); swagger-core
        // models them differently and needs its 3.1-aware mapper to write them back out.
        ObjectMapper schemaMapper = openApi.getSpecVersion() == SpecVersion.V31 ? Json31.mapper() : Json.mapper();

        List<EndpointSpec> endpoints = new ArrayList<>();
        openApi.getPaths().forEach((path, pathItem) -> {
            // readOperationsMap() maps each declared verb (GET, POST, ...) to its Operation.
            for (Map.Entry<PathItem.HttpMethod, Operation> op : pathItem.readOperationsMap().entrySet()) {
                endpoints.add(new EndpointSpec(path, op.getKey().name(), requestBodySchemaJson(op.getValue(), schemaMapper)));
            }
        });

        endpoints.sort(Comparator.comparing(EndpointSpec::path)
                .thenComparing(e -> METHOD_ORDER.indexOf(e.method())));
        return List.copyOf(endpoints);
    }

    private static String requestBodySchemaJson(Operation operation, ObjectMapper schemaMapper) {
        RequestBody body = operation.getRequestBody();
        if (body == null || body.getContent() == null || body.getContent().isEmpty()) {
            return null;
        }
        Content content = body.getContent();
        // Prefer JSON; otherwise take whatever media type the operation declares first.
        MediaType mediaType = content.containsKey("application/json")
                ? content.get("application/json")
                : content.values().iterator().next();
        Schema<?> schema = mediaType.getSchema();
        if (schema == null) {
            return null;
        }
        try {
            // swagger-core's preconfigured mappers know how to write Schema models cleanly
            // (omit nulls, handle the polymorphic schema types).
            return schemaMapper.writeValueAsString(schema);
        } catch (JsonProcessingException e) {
            throw new OpenApiParseException("Could not serialize request schema", e);
        }
    }
}
