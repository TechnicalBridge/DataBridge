package com.tbridge.debt.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.ForwardedHeaderFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/** Lee el peer del transporte antes de permitir la interpretación de cabeceras por Spring. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "canonical.proxy.enabled", havingValue = "true")
final class ProcedenciaServletFilter extends OncePerRequestFilter {
    private final Pattern gateway;
    private final ForwardedHeaderFilter forwarding = new ForwardedHeaderFilter();

    ProcedenciaServletFilter(@Value("${CONTACT_TRUSTED_PROXIES}") String peers,
            @Value("${server.forward-headers-strategy}") String strategy) {
        if (peers.isBlank() || !"none".equalsIgnoreCase(strategy)) {
            throw new IllegalArgumentException("Se requiere peer explícito y forwarding manual");
        }
        this.gateway = Pattern.compile(peers);
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String peer = request.getRemoteAddr();
        boolean trusted = peer != null && gateway.matcher(peer).matches();
        String ip = trusted ? unico(request, "X-Forwarded-For") : peer;
        if (!esLiteral(ip)) ip = "desconocido";
        final String origen = ip;
        var limpio = new HttpServletRequestWrapper(request) {
            private boolean permitido(String name) {
                if (name.equalsIgnoreCase("Forwarded") || name.equalsIgnoreCase("X-Real-IP")) return false;
                if (!name.toLowerCase(Locale.ROOT).startsWith("x-forwarded-")) return true;
                if (!trusted) return false;
                if (name.equalsIgnoreCase("X-Forwarded-Proto")) return "https".equals(unico(request, name));
                if (name.equalsIgnoreCase("X-Forwarded-Host")) return unico(request, name) != null;
                return false;
            }
            @Override public String getHeader(String name) {
                return permitido(name) ? super.getHeader(name) : null;
            }
            @Override public Enumeration<String> getHeaders(String name) {
                return permitido(name) ? super.getHeaders(name) : Collections.emptyEnumeration();
            }
            @Override public Enumeration<String> getHeaderNames() {
                return Collections.enumeration(Collections.list(super.getHeaderNames()).stream()
                        .filter(this::permitido).toList());
            }
            @Override public String getRemoteAddr() { return origen; }
            @Override public String getRemoteHost() { return origen; }
        };
        forwarding.doFilter(limpio, response, chain);
    }

    private static String unico(HttpServletRequest request, String name) {
        Enumeration<String> values = request.getHeaders(name);
        if (!values.hasMoreElements()) return null;
        String value = values.nextElement();
        return values.hasMoreElements() || value.indexOf(',') >= 0 ? null : value;
    }

    private static boolean esLiteral(String value) {
        if (value == null || value.isEmpty() || value.length() > 45
                || value.indexOf('%') >= 0 || value.indexOf('[') >= 0) return false;
        try {
            InetAddress parsed = InetAddress.ofLiteral(value);
            // Gateway ya normalizó IPv4-mapped y emite IPv4 sólo en decimal punteado.
            return value.indexOf(':') >= 0 || parsed.getHostAddress().equals(value);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
