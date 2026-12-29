package com.ticketledger.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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
}
