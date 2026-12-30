package com.astats.budget.contract;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.client.EntityExchangeResult;

/** Every operation of the contract, for tests that must cover new endpoints without being told. */
public record OpenApiOperations(
        String id, HttpMethod method, String path, boolean isPublic, boolean needsCsrf, boolean takesIds) {

    private static final List<OpenApiOperations> ALL = read();

    public static Stream<OpenApiOperations> all() {
        return ALL.stream();
    }

    private static List<OpenApiOperations> read() {
        OpenAPI spec = new OpenAPIV3Parser().read(ContractValidator.SPEC.toString());
        return spec.getPaths().entrySet().stream()
                .flatMap(path -> path.getValue().readOperationsMap().entrySet().stream()
                        .map(operation -> of(
                                spec,
                                HttpMethod.valueOf(operation.getKey().name()),
                                path.getKey(),
                                operation.getValue())))
                .toList();
    }

    private static OpenApiOperations of(OpenAPI spec, HttpMethod method, String path, Operation operation) {
        List<SecurityRequirement> security =
                operation.getSecurity() == null ? spec.getSecurity() : operation.getSecurity();
        String concretePath = path.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
        return new OpenApiOperations(
                operation.getOperationId(),
                method,
                concretePath,
                security.isEmpty(),
                security.stream().anyMatch(requirement -> requirement.containsKey("csrf")),
                path.contains("{") || queryHasIds(spec, operation) || bodyHasIds(spec, operation));
    }

    private static boolean queryHasIds(OpenAPI spec, Operation operation) {
        return operation.getParameters() != null
                && operation.getParameters().stream()
                        .filter(parameter -> "query".equals(parameter.getIn()))
                        .anyMatch(parameter -> hasIds(spec, parameter.getSchema()));
    }

    private static boolean bodyHasIds(OpenAPI spec, Operation operation) {
        return operation.getRequestBody() != null
                && operation.getRequestBody().getContent().values().stream()
                        .anyMatch(content -> hasIds(spec, content.getSchema()));
    }

    private static boolean hasIds(OpenAPI spec, Schema<?> schema) {
        if (schema == null) {
            return false;
        }
        if (schema.get$ref() != null) {
            String name = schema.get$ref().substring(schema.get$ref().lastIndexOf('/') + 1);
            return hasIds(spec, spec.getComponents().getSchemas().get(name));
        }
        return "uuid".equals(schema.getFormat())
                || hasIds(spec, schema.getItems())
                || (schema.getProperties() != null
                        && schema.getProperties().values().stream().anyMatch(property -> hasIds(spec, property)));
    }

    /** Whether the exchange was for this operation. */
    boolean matches(EntityExchangeResult<?> exchange) {
        // The path has a random UUID where the contract has a parameter.
        String pattern = path.replaceAll("[0-9a-f-]{36}", "[^/]+");
        return method.equals(exchange.getMethod())
                && exchange.getUrl().getRawPath().matches(pattern);
    }

    public boolean isUnsafe() {
        return !method.equals(HttpMethod.GET) && !method.equals(HttpMethod.HEAD);
    }

    @Override
    public String toString() {
        return method + " " + path;
    }
}
