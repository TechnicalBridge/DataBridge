package com.tbridge.gateway.filter;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.*;

class ObservacionReputacionFilterTest {
    @Test
    void observaSoloElAtributoVerificadoYNoInterrumpeLaCadena() {
        try (var metrics = new SimpleMeterRegistry()) {
            var filter = new ObservacionReputacionFilter(metrics,
                    "192.0.2.5,CL,match;2001:db8::5,JP,neutral",
                    Duration.ofMinutes(10), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
            solicitar(filter, "192.0.2.5");
            solicitar(filter, "192.0.2.5");
            solicitar(filter, "2001:db8::5");
            solicitar(filter, null);
            assertEquals(2, metrics.get("g2.procedencia.observaciones").tags("motivo", "coincidencia", "geo", "CL").counter().count());
            assertEquals(1, metrics.get("g2.procedencia.observaciones").tags("motivo", "sin_coincidencia", "geo", "JP").counter().count());
            assertEquals(1, metrics.get("g2.procedencia.observaciones").tags("motivo", "origen_desconocido", "geo", "sin_senal").counter().count());
        }
    }

    @Test
    void sinFuenteNoEmiteSenalGeograficaNiBloquea() {
        try (var metrics = new SimpleMeterRegistry()) {
            solicitar(new ObservacionReputacionFilter(metrics, "", Duration.ofMinutes(1),
                    Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)), "192.0.2.5");
            assertEquals(1, metrics.get("g2.procedencia.observaciones")
                    .tags("motivo", "fuente_no_vigente", "geo", "sin_senal").counter().count());
        }
    }

    private void solicitar(ObservacionReputacionFilter filter, String ip) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/me")
                .header("X-Forwarded-For", "192.0.2.5"));
        if (ip != null) exchange.getAttributes().put(ProcedenciaCanonicaFilter.ORIGEN,
                new ProcedenciaCanonicaFilter.Origen(ip, "localhost:8443"));
        assertDoesNotThrow(() -> filter.filter(exchange, e -> {
            assertSame(exchange, e);
            return Mono.empty();
        }).block());
    }
}
