package com.tbridge.gateway.filter;

import com.github.benmanes.caffeine.cache.Cache;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.TimeMeter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * El limitador: un cupo estrecho para lo que se puede adivinar (el codigo de
 * acceso) y uno general para todo lo demas, contado por cliente.
 */
@ExtendWith(MockitoExtension.class)
class RateLimitFilterTest {

    private static final String CONFIABLES = "127\\.0\\.0\\.1|172\\.(1[6-9]|2[0-9]|3[01])\\..*";

    @Mock
    private GatewayFilterChain cadena;

    private RateLimitFilter limitador;

    @BeforeEach
    void preparar() {
        //  2 intentos de acceso y 3 peticiones generales por minuto.
        limitador = new RateLimitFilter(2, 1, 3, 1, CONFIABLES);
        lenient().when(cadena.filter(any())).thenReturn(Mono.empty());
    }

    private HttpStatus pedir(String metodo, String ruta, String ip) {
        return (HttpStatus) intercambiar(metodo, ruta, ip).getResponse().getStatusCode();
    }

    private MockServerWebExchange intercambiar(String metodo, String ruta, String ip) {
        MockServerWebExchange intercambio = MockServerWebExchange.from(MockServerHttpRequest
                .method(org.springframework.http.HttpMethod.valueOf(metodo), ruta)
                .remoteAddress(new InetSocketAddress(ip, 50000)));
        limitador.filter(intercambio, cadena).block();
        return intercambio;
    }

    @Test
    void el_codigo_de_acceso_tiene_su_propio_cupo_estrecho() {
        assertNull(pedir("POST", "/api/auth/acceso", "203.0.113.7"));
        assertNull(pedir("POST", "/api/auth/acceso", "203.0.113.7"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, pedir("POST", "/api/auth/acceso", "203.0.113.7"));

        //  Agotarlo no deja a esa persona sin el resto del portal.
        assertNull(pedir("GET", "/api/debts", "203.0.113.7"));
    }

    @Test
    void cada_cliente_cuenta_por_separado() {
        for (int i = 0; i < 3; i++) {
            assertNull(pedir("GET", "/api/debts", "203.0.113.7"));
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, pedir("GET", "/api/debts", "203.0.113.7"));
        assertNull(pedir("GET", "/api/debts", "198.51.100.4"));
    }

    @Test
    void renovar_la_sesion_no_gasta_el_cupo_del_codigo() {
        //  Cada recarga de la pagina renueva la sesion: con el cupo estrecho,
        //  diez recargas en un minuto dejaban a alguien afuera.
        for (int i = 0; i < 3; i++) {
            assertNull(pedir("POST", "/api/auth/refresh", "203.0.113.7"));
        }
        assertNull(pedir("POST", "/api/auth/acceso", "203.0.113.7"));
    }

    @Test
    void las_consultas_previas_del_navegador_no_cuentan() {
        for (int i = 0; i < 10; i++) {
            assertNull(pedir("OPTIONS", "/api/auth/acceso", "203.0.113.7"));
        }
    }

    @Test
    void retry_after_refleja_la_recarga_en_ambas_cuotas() {
        String ip = "203.0.113.7";
        var reloj = new AtomicLong();
        var tiempo = new TimeMeter() {
            public long currentTimeNanos() { return reloj.get(); }
            public boolean isWallClockBased() { return false; }
        };
        var cache = cache();
        cache.put("auth:" + ip, Bucket.builder().withCustomTimePrecision(tiempo)
                .addLimit(l -> l.capacity(1).refillGreedy(1, Duration.ofMillis(1500))).build());
        cache.put("api:" + ip, Bucket.builder().withCustomTimePrecision(tiempo)
                .addLimit(l -> l.capacity(1).refillGreedy(1, Duration.ofSeconds(4))).build());

        assertNull(retryAfter("POST", "/api/auth/acceso", ip));
        assertNull(retryAfter("GET", "/api/debts", ip));
        assertEquals("2", retryAfter("POST", "/api/auth/acceso", ip));
        assertEquals("4", retryAfter("GET", "/api/debts", ip));
        reloj.set(500_000_000);
        assertEquals("1", retryAfter("POST", "/api/auth/acceso", ip));
        reloj.set(1_499_999_999);
        assertEquals("1", retryAfter("POST", "/api/auth/acceso", ip));
        reloj.incrementAndGet();
        assertNull(retryAfter("POST", "/api/auth/acceso", ip));
        verify(cadena, times(3)).filter(any());
    }

    @Test
    void rechazos_concurrentes_no_consumen_ni_invocan_al_upstream() {
        String ip = "203.0.113.7";
        long admitidas = IntStream.range(0, 8).parallel()
                .filter(i -> retryAfter("POST", "/api/auth/acceso", ip) == null)
                .count();
        assertEquals(2, admitidas);
        verify(cadena, times(2)).filter(any());
    }

    private String retryAfter(String metodo, String ruta, String ip) {
        var respuesta = intercambiar(metodo, ruta, ip).getResponse();
        String espera = respuesta.getHeaders().getFirst(HttpHeaders.RETRY_AFTER);
        assertEquals(espera == null ? null : HttpStatus.TOO_MANY_REQUESTS, respuesta.getStatusCode());
        return espera;
    }

    @SuppressWarnings("unchecked")
    private Cache<String, Bucket> cache() {
        return (Cache<String, Bucket>) ReflectionTestUtils.getField(limitador, "buckets");
    }

    @Test
    void la_cache_tiene_limite_y_elimina_ips_inactivas() {
        var cache = cache();
        assertEquals(50_000, cache.policy().eviction().orElseThrow().getMaximum());
        assertEquals(java.time.Duration.ofMinutes(10),
                cache.policy().expireAfterAccess().orElseThrow().getExpiresAfter());
    }
}
