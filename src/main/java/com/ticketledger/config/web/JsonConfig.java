package com.ticketledger.config.web;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;

@Configuration
public class JsonConfig {

    /** Otherwise Jackson reads "true", "" and 1 as booleans, and a mistake of the client goes unnoticed. */
    @Bean
    public JsonMapperBuilderCustomizer onlyRealBooleans() {
        return mapper -> mapper.withCoercionConfig(
                LogicalType.Boolean,
                booleans -> booleans.setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail));
    }

    /** Otherwise a field of a PATCH that was not sent looks like one that was sent as null, and would be emptied. */
    @Bean
    public JsonMapperBuilderCustomizer missingIsNotNull() {
        return mapper -> mapper.enable(DeserializationFeature.USE_NULL_FOR_MISSING_REFERENCE_VALUES);
    }
}
