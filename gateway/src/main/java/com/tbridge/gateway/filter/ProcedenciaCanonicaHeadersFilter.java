package com.tbridge.gateway.filter;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.headers.HttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;

/** Emite sólo los valores del salto verificado, después de los filtros de cabeceras del Gateway. */
@Component
@ConditionalOnProperty(name = "canonical.proxy.enabled", havingValue = "true")
final class ProcedenciaCanonicaHeadersFilter implements HttpHeadersFilter, Ordered {
    @Override
    public HttpHeaders filter(HttpHeaders incoming, ServerWebExchange exchange) {
        var outgoing = new HttpHeaders();
        incoming.forEach((name, values) -> {
            if (!ProcedenciaCanonicaFilter.reenviada(name)) outgoing.addAll(name, values);
        });
        ProcedenciaCanonicaFilter.Origen origen = exchange.getAttribute(ProcedenciaCanonicaFilter.ORIGEN);
        if (origen != null) {
            if (origen.ip() != null) outgoing.set("X-Forwarded-For", origen.ip());
            outgoing.set("X-Forwarded-Proto", "https");
            outgoing.set("X-Forwarded-Host", origen.autoridad());
        }
        return outgoing;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
