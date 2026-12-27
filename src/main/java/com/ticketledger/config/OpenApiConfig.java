package com.ticketledger.config;

import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.docs.ApiErrors;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.responses.ApiResponse;

@Configuration
@OpenAPIDefinition(
        info =
                @Info(
                        title = "TicketLedger API",
                        version = "v1",
                        description = "Every answer has the same shape: success, data, error with a machine-readable "
                                + "code, and meta with the request ID."))
@SecurityScheme(name = OpenApiConfig.BEARER, type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
public class OpenApiConfig {

    public static final String BEARER = "bearer";

    /** Turns {@link ApiError} annotations into responses, one entry for each status. */
    @Bean
    public OperationCustomizer documentErrors() {
        return (operation, handler) -> {
            Map<HttpStatus, String> reasons =
                    AnnotatedElementUtils.findMergedRepeatableAnnotations(
                                    handler.getMethod(), ApiError.class, ApiErrors.class)
                            .stream()
                            .collect(Collectors.groupingBy(
                                    error -> error.value().getStatus(),
                                    TreeMap::new,
                                    Collectors.mapping(
                                            error -> "- `%s`: %s".formatted(error.value(), error.when()),
                                            Collectors.joining("\n"))));
            reasons.forEach((status, text) -> operation
                    .getResponses()
                    .addApiResponse(String.valueOf(status.value()), new ApiResponse().description(text)));
            return operation;
        };
    }
}
