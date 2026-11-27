package com.tbridge.gateway.filter;

import io.netty.util.NetUtil;
import java.net.InetAddress;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Contrato de un único salto para el tramo aislado Nginx → Gateway. */
@Component
@ConditionalOnProperty(name = "canonical.proxy.enabled", havingValue = "true")
final class ProcedenciaCanonicaFilter implements GlobalFilter, Ordered {
    static final String ORIGEN = ProcedenciaCanonicaFilter.class.getName() + ".origen";
    static final String DESCONOCIDO = "desconocido";
    private final Pattern nginx;

    ProcedenciaCanonicaFilter(@Value("${TRUSTED_PROXIES}") String peers, Environment env) {
        nginx = Pattern.compile(peers);
        if (peers.isBlank() || !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy"))
                || !"false".equalsIgnoreCase(env.getProperty("spring.cloud.gateway.server.webflux.forwarded.enabled"))
                || !"false".equalsIgnoreCase(env.getProperty("spring.cloud.gateway.server.webflux.x-forwarded.enabled"))) {
            throw new IllegalArgumentException("El contrato de procedencia requiere un peer explícito y forwarding manual");
        }
    }

    @Override public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }

    @Override public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        var request = exchange.getRequest();
        var socket = request.getRemoteAddress();
        if (socket == null || socket.getAddress() == null
                || !nginx.matcher(socket.getAddress().getHostAddress()).matches()) {
            exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
            return exchange.getResponse().setComplete();
        }
        HttpHeaders incoming = request.getHeaders();
        String ip = literal(unico(incoming, "X-Forwarded-For"));
        String proto = unico(incoming, "X-Forwarded-Proto");
        String host = unico(incoming, HttpHeaders.HOST);
        if (!"https".equals(proto) || !autoridadValida(host)) {
            exchange.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);
            return exchange.getResponse().setComplete();
        }
        exchange.getAttributes().put(ORIGEN, ip == null ? DESCONOCIDO : ip);
        var limpio = request.mutate().headers(headers -> {
            List.copyOf(headers.keySet()).stream().filter(ProcedenciaCanonicaFilter::reenviada)
                    .forEach(headers::remove);
            if (ip != null) headers.set("X-Forwarded-For", ip);
            headers.set("X-Forwarded-Proto", proto);
            headers.set("X-Forwarded-Host", host);
        }).build();
        return chain.filter(exchange.mutate().request(limpio).build());
    }

    private static boolean autoridadValida(String host) {
        if (host == null || host.isBlank()) return false;
        try {
            URI uri = URI.create("https://" + host);
            return host.equals(uri.getRawAuthority()) && uri.getHost() != null
                    && uri.getRawUserInfo() == null && uri.getPort() <= 65535;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static String unico(HttpHeaders headers, String name) {
        List<String> values = headers.get(name);
        return values == null || values.size() != 1 ? null : values.getFirst();
    }

    private static boolean reenviada(String name) {
        return name.equalsIgnoreCase("Forwarded") || name.equalsIgnoreCase("X-Real-IP")
                || name.toLowerCase(Locale.ROOT).startsWith("x-forwarded-");
    }

    static String literal(String value) {
        if (value == null || value.isEmpty() || value.length() > 45
                || value.indexOf('%') >= 0 || value.indexOf('[') >= 0) return null;
        if (value.indexOf('.') >= 0) {
            String v4 = value.substring(value.lastIndexOf(':') + 1);
            String[] octetos = v4.split("\\.", -1);
            if (octetos.length != 4) return null;
            for (String octeto : octetos) {
                if (octeto.isEmpty() || (octeto.length() > 1 && octeto.startsWith("0"))) return null;
            }
        }
        if (!(NetUtil.isValidIpV4Address(value) || NetUtil.isValidIpV6Address(value))) return null;
        try {
            return NetUtil.toAddressString(InetAddress.ofLiteral(value));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
