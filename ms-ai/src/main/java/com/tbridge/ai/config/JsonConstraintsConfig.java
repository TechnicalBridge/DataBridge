package com.tbridge.ai.config;

import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class JsonConstraintsConfig {
    @Bean
    Jackson2ObjectMapperBuilderCustomizer profundidadJson() {
        // El contrato de chat sólo necesita el objeto, la lista y los turnos.
        return builder -> builder.postConfigurer(mapper -> {
            var factory = mapper.getFactory();
            factory.setStreamReadConstraints(factory.streamReadConstraints().rebuild()
                    .maxNestingDepth(32)
                    .build());
        });
    }
}
