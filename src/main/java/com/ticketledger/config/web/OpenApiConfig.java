package com.ticketledger.config.web;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.docs.ApiErrors;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;

@Configuration
@OpenAPIDefinition(
        info =
                @Info(
                        title = "TicketLedger API",
                        version = "v1",
                        description = "Errors follow RFC 9457 and add a machine-readable code. Each answer names its "
                                + "request in the header X-Request-ID. Everything below /admin and /owner needs a "
                                + "second factor, see there: without an app the answer is 403 "
                                + "SECOND_FACTOR_SETUP_REQUIRED. Refunds and changes below /owner need a code of the last "
                                + "five minutes. If it is missing, the answer is 403 SECOND_FACTOR_REQUIRED."))
@SecurityScheme(name = OpenApiConfig.BEARER, type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
public class OpenApiConfig {

    public static final String BEARER = "bearer";

    private static final String PROBLEM_SCHEMA = "Problem";
    private static final Content PROBLEM = new Content()
            .addMediaType(
                    MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                    new io.swagger.v3.oas.models.media.MediaType().schema(new Schema<>().$ref(PROBLEM_SCHEMA)));

    /** Spring's own schema of an error does not know the fields that we add. */
    @Bean
    public OpenApiCustomizer describeErrorBody() {
        Schema<?> fieldProblem =
                new ObjectSchema().addProperty("field", new StringSchema()).addProperty("message", new StringSchema());
        Schema<?> fieldProblems = new ArraySchema().description("The wrong fields, only for INVALID_REQUEST");
        fieldProblems.setItems(fieldProblem);

        Schema<?> problem = new ObjectSchema()
                .addProperty("title", new StringSchema().description("Name of the HTTP status"))
                .addProperty("status", new IntegerSchema())
                .addProperty("detail", new StringSchema().description("For people; may change"))
                .addProperty("code", new StringSchema().description("For programs; does not change"))
                .addProperty("requestId", new StringSchema().description("Tell it to the support"))
                .addProperty("context", new ObjectSchema().description("Details, such as the seats that are taken"))
                .addProperty("errors", fieldProblems);
        problem.setRequired(List.of("title", "status", "detail", "code", "requestId"));
        return openApi -> openApi.getComponents().addSchemas(PROBLEM_SCHEMA, problem);
    }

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
                    .addApiResponse(
                            String.valueOf(status.value()),
                            new ApiResponse().description(text).content(PROBLEM)));
            return operation;
        };
    }
}
