package com.kjhaveri.scheduler.api;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;

/** The part of strict JSON (D-030, D-048) that application.properties does not cover. */
@Configuration
class JacksonConfig {

    /** Without this, {@code "stepId": 123} would silently become {@code "123"}. */
    @Bean
    JsonMapperBuilderCustomizer rejectNonStringsForTextFields() {
        return builder -> builder.withCoercionConfig(LogicalType.Textual, config -> config
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }

    /** Without this, {@code "priority": "  "} would silently become {@code null}. */
    @Bean
    JsonMapperBuilderCustomizer rejectBlankStringsForNumberFields() {
        return builder -> builder.withCoercionConfig(LogicalType.Integer, config -> config
                .setAcceptBlankAsEmpty(false));
    }

    /** Without this, the last of two {@code dependencies} fields would silently win (D-048). */
    @Bean
    JsonMapperBuilderCustomizer rejectRepeatedFields() {
        return builder -> builder.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION);
    }
}
