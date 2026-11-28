package com.tbridge.gateway.filter;

import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import static org.junit.jupiter.api.Assertions.*;

class ProcedenciaCanonicaFilterTest {
    private final ProcedenciaCanonicaFilter filter = new ProcedenciaCanonicaFilter("127[.]0[.]0[.]1",
            new MockEnvironment().withProperty("server.forward-headers-strategy", "none")
                    .withProperty("spring.cloud.gateway.server.webflux.forwarded.enabled", "false")
                    .withProperty("spring.cloud.gateway.server.webflux.x-forwarded.enabled", "false"));

    private final ProcedenciaCanonicaHeadersFilter cabeceras = new ProcedenciaCanonicaHeadersFilter();

    private MockServerWebExchange exchange(String peer, String... forHeaders) {
        var r = MockServerHttpRequest.get("/api/auth/perfil").remoteAddress(new InetSocketAddress(peer, 1234))
                .header("Host", "portal.test:8443").header("X-Forwarded-Proto", "https")
                .header("Forwarded", "for=bad").header("X-Real-IP", "bad");
        for (String value : forHeaders) r.header("X-Forwarded-For", value);
        return MockServerWebExchange.from(r.build());
    }

    @Test void peerAjenoNoLlegaALaRuta() {
        var e = exchange("192.0.2.1", "192.0.2.3");
        filter.filter(e, unused -> { throw new AssertionError(); }).block();
        assertEquals(HttpStatus.FORBIDDEN, e.getResponse().getStatusCode());
    }

    @Test void limiteYCIDRCompartenLiteralConElServicio() {
        filter.filter(exchange("127.0.0.1", "::ffff:192.0.2.5"), e -> {
            assertEquals("192.0.2.5", new ClienteReal("").de(e));
            var h = cabeceras.filter(e.getRequest().getHeaders(), e);
            assertEquals("192.0.2.5", h.getFirst("X-Forwarded-For"));
            assertEquals("https", h.getFirst("X-Forwarded-Proto"));
            assertEquals("portal.test:8443", h.getFirst("X-Forwarded-Host"));
            assertNull(h.getFirst("X-Real-IP"));
            assertNull(h.getFirst("Forwarded"));
            return Mono.empty();
        }).block();
    }

    @Test void valoresAmbiguosUsanUnUnicoOrigenDeContingencia() {
        for (String[] valores : new String[][] {{}, {"invalido"}, {"192.0.2.1,192.0.2.2"},
                {"192.0.2.1", "192.0.2.2"}, {"010.0.0.1"}, {"fe80::1%2"}}) {
            filter.filter(exchange("127.0.0.1", valores), e -> {
                assertEquals("desconocido", new ClienteReal("").de(e));
                assertNull(cabeceras.filter(e.getRequest().getHeaders(), e).getFirst("X-Forwarded-For"));
                return Mono.empty();
            }).block();
        }
        assertEquals("2001:db8::1", ProcedenciaCanonicaFilter.literal("2001:0db8:0:0:0:0:0:1"));
    }
}
