package com.tbridge.gateway.filter;

import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;
import static org.junit.jupiter.api.Assertions.*;

class PoliticaRutasFilterTest {
    private record Resultado(MockServerWebExchange exchange, boolean avanza) {}

    private Resultado probar(boolean docs, HttpMethod method, String path) {
        var request = MockServerHttpRequest.method(method, URI.create(path)).build();
        var exchange = MockServerWebExchange.from(request);
        var paso = new AtomicBoolean();
        new PoliticaRutasFilter(docs).filter(exchange, e -> {
            paso.set(true);
            return Mono.empty();
        }).block();
        return new Resultado(exchange, paso.get());
    }

    @Test
    void rutasReservadasNoSeEnrutan() {
        for (String path : List.of("/internal/contacto", "/api/internal/contacto", "/actuator/env",
                "/v3/api-docs/ms-auth/interno", "/api/debts/publico/reservado", "/api/auth/no-registrada")) {
            var result = probar(true, HttpMethod.GET, path);
            assertEquals(HttpStatus.NOT_FOUND, result.exchange().getResponse().getStatusCode(), path);
            assertFalse(result.avanza(), path);
        }
    }

    @Test
    void rechazaRutasAmbiguasAntesDelHandler() {
        for (String path : List.of("/api//debts", "/api/debts/./resumen", "/api/debts/%2e%2e/a",
                "/api/debts/ejemplo%2Fotro", "/api/debts/x;atributo=z", "/api/debts/%00", "/api/debts/%ff")) {
            var result = probar(true, HttpMethod.GET, path);
            assertEquals(HttpStatus.BAD_REQUEST, result.exchange().getResponse().getStatusCode(), path);
            assertFalse(result.avanza(), path);
        }
    }

    @Test
    void admiteUtf8ValidoYNoAnalizaLaConsultaFirmada() {
        assertTrue(probar(true, HttpMethod.POST, "/api/debts/campanas/campa%C3%B1a-a/estado").avanza());
        assertTrue(probar(true, HttpMethod.GET, "/api/payments/public/webpay/retorno?fixture=%2F%25").avanza());
    }

    @Test
    void aplicaMetodosSinBloquearPreflightNiSalud() {
        var result = probar(true, HttpMethod.GET, "/api/debts/publico/correo/deshacer");
        assertFalse(result.avanza());
        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, result.exchange().getResponse().getStatusCode());
        assertEquals(java.util.Set.of(HttpMethod.POST, HttpMethod.OPTIONS), result.exchange().getResponse().getHeaders().getAllow());
        assertEquals(HttpStatus.OK, probar(true, HttpMethod.OPTIONS, "/api/debts/publico/correo/deshacer").exchange().getResponse().getStatusCode());
        assertTrue(probar(true, HttpMethod.PATCH, "/api/debts/mis-datos/telefono").avanza());
        assertTrue(probar(false, HttpMethod.GET, "/actuator/health").avanza());
    }

    @Test
    void laSaludAiRespetaElMetodoPublicadoPorElServicio() {
        assertTrue(probar(true, HttpMethod.GET, "/api/ai/salud").avanza());
        var head = probar(true, HttpMethod.HEAD, "/api/ai/salud");
        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, head.exchange().getResponse().getStatusCode());
        assertEquals(java.util.Set.of(HttpMethod.GET, HttpMethod.OPTIONS),
                head.exchange().getResponse().getHeaders().getAllow());
        assertFalse(head.avanza());
    }

    @Test
    void losPatronesPublicosConservanSoloSusOperaciones() {
        for (String path : List.of("/api/payments/public/1", "/api/payments/public/1/webpay")) {
            assertTrue(probar(true, HttpMethod.GET, path).avanza());
            assertTrue(probar(true, HttpMethod.HEAD, path).avanza());
            assertEquals(HttpStatus.METHOD_NOT_ALLOWED, probar(true, HttpMethod.POST, path)
                    .exchange().getResponse().getStatusCode());
        }
        for (String path : List.of("/api/payments/public/1/confirm",
                "/api/payments/public/1/verificar", "/api/payments/public/1/cancelar",
                "/api/payments/webhooks/khipu", "/api/payments/webhooks/mercadopago",
                "/api/payments/webhooks/webpay")) {
            assertTrue(probar(true, HttpMethod.POST, path).avanza());
            assertEquals(HttpStatus.METHOD_NOT_ALLOWED, probar(true, HttpMethod.GET, path)
                    .exchange().getResponse().getStatusCode());
        }
        assertEquals(HttpStatus.NOT_FOUND, probar(true, HttpMethod.POST, "/api/payments/webhooks/otro")
                .exchange().getResponse().getStatusCode());
    }

    @Test
    void swaggerDesactivadoTampocoExponeDocumentacionDeServicios() {
        for (String docs : List.of("/swagger-ui/index.html", "/v3/api-docs/ms-debt/integracion",
                "/v3/api-docs/swagger-config", "/webjars/swagger-ui/swagger-ui.css")) {
            assertTrue(probar(true, HttpMethod.GET, docs).avanza());
            assertEquals(HttpStatus.NOT_FOUND, probar(false, HttpMethod.GET, docs).exchange().getResponse().getStatusCode());
        }
    }
}
