package com.tbridge.gateway.integration;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.forward-headers-strategy=none",
        "canonical.proxy.enabled=true",
        "g2.reputation.observe=true",
        "g2.reputation.fixture=2001:db8::5,JP,neutral;192.0.2.51,CL,match",
        "TRUSTED_PROXIES=127[.]0[.]0[.]1",
        "spring.cloud.gateway.server.webflux.forwarded.enabled=false",
        "spring.cloud.gateway.server.webflux.x-forwarded.enabled=false"
})
class ProcedenciaCanonicaHttpTest {
    private static final HttpServer upstream = iniciar();

    private static HttpServer iniciar() {
        try {
            var mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mock.createContext("/", request -> {
                for (String field : List.of("X-Forwarded-For", "X-Forwarded-Proto", "X-Forwarded-Host",
                        "Forwarded", "X-Real-IP")) {
                    var values = request.getRequestHeaders().get(field);
                    if (values != null) request.getResponseHeaders().add("X-Observed-" + field, String.join(",", values));
                }
                request.sendResponseHeaders(204, -1);
                request.close();
            });
            mock.start();
            return mock;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    @DynamicPropertySource
    static void propiedades(DynamicPropertyRegistry registry) {
        registry.add("app.servicios.debt", () -> "http://127.0.0.1:" + upstream.getAddress().getPort());
    }

    @Autowired private WebTestClient http;
    @Autowired private MeterRegistry metricas;

    @Test
    void emiteElOrigenVerificadoDespuesDeLaLimpiezaDeSpringCloud() {
        http.get().uri("/api/debts/1")
                .header("Host", "portal.test:8443")
                .header("X-Forwarded-For", "::ffff:192.0.2.51")
                .header("X-Forwarded-Proto", "https")
                .header("Forwarded", "for=192.0.2.60")
                .header("X-Real-IP", "192.0.2.61")
                .exchange().expectStatus().isNoContent()
                .expectHeader().valueEquals("X-Observed-X-Forwarded-For", "192.0.2.51")
                .expectHeader().valueEquals("X-Observed-X-Forwarded-Proto", "https")
                .expectHeader().valueEquals("X-Observed-X-Forwarded-Host", "portal.test:8443")
                .expectHeader().doesNotExist("X-Observed-Forwarded")
                .expectHeader().doesNotExist("X-Observed-X-Real-IP");
    }

    @Test
    void conservaEsquemaYAutoridadCuandoElOrigenNoEstaDisponible() {
        http.get().uri("/api/debts/1")
                .header("Host", "portal.test:8443")
                .header("X-Forwarded-Proto", "https")
                .exchange().expectStatus().isNoContent()
                .expectHeader().valueEquals("X-Observed-X-Forwarded-Proto", "https")
                .expectHeader().doesNotExist("X-Observed-X-Forwarded-For");
    }

    @Test
    void comprimeIpv6YEmiteObservacionSinCambiarLaRespuesta() {
        http.get().uri("/api/debts/1")
                .header("Host", "portal.test:8443")
                .header("X-Forwarded-For", "2001:0db8:0:0:0:0:0:5")
                .header("X-Forwarded-Proto", "https")
                .exchange().expectStatus().isNoContent()
                .expectHeader().valueEquals("X-Observed-X-Forwarded-For", "2001:db8::5");
        org.junit.jupiter.api.Assertions.assertEquals(1, metricas.get("g2.procedencia.observaciones")
                .tags("motivo", "sin_coincidencia", "geo", "JP").counter().count());
    }

    @AfterAll
    static void cerrar() {
        upstream.stop(0);
    }
}
