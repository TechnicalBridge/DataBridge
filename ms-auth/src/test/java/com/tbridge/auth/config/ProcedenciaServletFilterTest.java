package com.tbridge.auth.config;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.*;

class ProcedenciaServletFilterTest {
    @Test void soloGatewayPuedeAportarOrigenYEsquema() throws Exception {
        for (boolean trusted : new boolean[]{true, false}) {
            String peer = trusted ? "192.0.2.1" : "192.0.2.8";
            var request = new MockHttpServletRequest("GET", "/");
            request.setRemoteAddr(peer);
            request.addHeader("X-Forwarded-For", "2001:db8::1");
            request.addHeader("Forwarded", "for=198.51.100.1");
            request.addHeader("X-Forwarded-Proto", "https");
            request.addHeader("X-Forwarded-Host", "portal.test:8443");
            new ProcedenciaServletFilter("192[.]0[.]2[.]1", "none").doFilter(request, new MockHttpServletResponse(), (req,res) -> {
                var http = (HttpServletRequest) req;
                assertEquals(trusted ? "2001:db8::1" : peer, req.getRemoteAddr());
                assertEquals(trusted ? "https" : "http", req.getScheme());
                if (trusted) assertEquals(8443, req.getServerPort());
                assertNull(http.getHeader("Forwarded"));
                assertNull(http.getHeader("X-Forwarded-For"));
            });
        }
    }

    @Test void origenAusenteODuplicadoSeAgrupa() throws Exception {
        var filter = new ProcedenciaServletFilter("192[.]0[.]2[.]1", "none");
        for (boolean duplicar : new boolean[]{false, true}) {
            var request = new MockHttpServletRequest("GET", "/");
            request.setRemoteAddr("192.0.2.1");
            if (duplicar) {
                request.addHeader("X-Forwarded-For", "192.0.2.2");
                request.addHeader("X-Forwarded-For", "192.0.2.3");
            }
            filter.doFilter(request, new MockHttpServletResponse(), (req,res) ->
                    assertEquals("desconocido", req.getRemoteAddr()));
        }
    }
}
