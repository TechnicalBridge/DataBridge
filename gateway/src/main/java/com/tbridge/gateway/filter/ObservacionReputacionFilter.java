package com.tbridge.gateway.filter;

import com.tbridge.gateway.reputation.ReputacionLocal;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Perfil G2 con datos sintéticos locales. Las métricas no participan en la admisión. */
@Component
@ConditionalOnProperty(name = {"canonical.proxy.enabled", "g2.reputation.observe"}, havingValue = "true")
final class ObservacionReputacionFilter implements GlobalFilter, Ordered {
    private static final int MAX_ENTRADAS = 256;
    private final Clock reloj;
    private final ReputacionLocal reputacion;
    private final Map<InetAddress, String> paises;
    private final Instant vence;
    private final MeterRegistry metricas;

    @org.springframework.beans.factory.annotation.Autowired
    ObservacionReputacionFilter(MeterRegistry metricas,
            @Value("${g2.reputation.fixture:}") String registros,
            @Value("${g2.reputation.ttl:PT10M}") Duration ttl) {
        this(metricas, registros, ttl, Clock.systemUTC());
    }

    ObservacionReputacionFilter(MeterRegistry metricas, String registros, Duration ttl, Clock reloj) {
        if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofHours(1)) > 0
                || registros.length() > 20_000) {
            throw new IllegalArgumentException("Política sintética G2 inválida");
        }
        this.metricas = metricas;
        this.reloj = reloj;
        vence = reloj.instant().plus(ttl);
        reputacion = new ReputacionLocal(reloj, MAX_ENTRADAS);
        Map<InetAddress, Instant> coincidencias = new HashMap<>();
        Map<InetAddress, String> geo = new HashMap<>();
        if (!registros.isBlank()) {
            String[] entradas = registros.split(";", -1);
            if (entradas.length > MAX_ENTRADAS) throw new IllegalArgumentException("Capacidad G2 excedida");
            for (String entrada : entradas) {
                String[] campos = entrada.split(",", -1);
                String literal = campos.length == 3 ? ProcedenciaCanonicaFilter.literal(campos[0]) : null;
                if (literal == null || !campos[1].matches("[A-Z]{2}")
                        || !("match".equals(campos[2]) || "neutral".equals(campos[2]))) {
                    throw new IllegalArgumentException("Entrada sintética G2 inválida");
                }
                InetAddress ip = InetAddress.ofLiteral(literal);
                if (geo.putIfAbsent(ip, campos[1]) != null) {
                    throw new IllegalArgumentException("Origen sintético duplicado");
                }
                if ("match".equals(campos[2])) coincidencias.put(ip, vence);
            }
            reputacion.actualizar(1, vence, coincidencias);
        }
        paises = Map.copyOf(geo);
    }

    @Override public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ProcedenciaCanonicaFilter.Origen origen = exchange.getAttribute(ProcedenciaCanonicaFilter.ORIGEN);
        InetAddress ip = origen == null || origen.ip() == null ? null : InetAddress.ofLiteral(origen.ip());
        var motivo = reputacion.evaluar(ip);
        String pais = ip == null || !reloj.instant().isBefore(vence) ? null : paises.get(ip);
        // Cardinalidad acotada: motivos fijos y, como máximo, los países de la fixture.
        metricas.counter("g2.procedencia.observaciones",
                "motivo", motivo.name().toLowerCase(Locale.ROOT),
                "geo", pais == null ? "sin_senal" : pais).increment();
        return chain.filter(exchange);
    }
}
