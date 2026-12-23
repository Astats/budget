package com.astats.budget.contract;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.http.HttpMethod;

/** Every operation of the contract, for tests that must cover new endpoints without being told. */
public record OpenApiOperations(HttpMethod method, String path, boolean isPublic, boolean needsCsrf) {

    public static Stream<OpenApiOperations> all() {
        OpenAPI spec = new OpenAPIV3Parser().read(ContractValidator.SPEC.toString());
        return spec.getPaths().entrySet().stream()
                .flatMap(path -> path.getValue().readOperationsMap().entrySet().stream()
                        .map(operation -> of(
                                spec,
                                HttpMethod.valueOf(operation.getKey().name()),
                                path.getKey(),
                                operation.getValue())));
    }

    private static OpenApiOperations of(OpenAPI spec, HttpMethod method, String path, Operation operation) {
        List<SecurityRequirement> security =
                operation.getSecurity() == null ? spec.getSecurity() : operation.getSecurity();
        String concretePath = path.replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
        return new OpenApiOperations(
                method,
                concretePath,
                security.isEmpty(),
                security.stream().anyMatch(requirement -> requirement.containsKey("csrf")));
    }

    public boolean isUnsafe() {
        return !method.equals(HttpMethod.GET) && !method.equals(HttpMethod.HEAD);
    }

    @Override
    public String toString() {
        return method + " " + path;
    }
}
