package com.tbridge.gateway.filter;

import java.net.URI;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.reactive.CorsUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
final class PoliticaRutasFilter implements WebFilter {
    private static final Set<HttpMethod> LECTURA = Set.of(HttpMethod.GET, HttpMethod.HEAD);
    private static final Set<HttpMethod> ESCRITURA = Set.of(HttpMethod.POST);
    private static final Set<HttpMethod> LECTURA_Y_POST = Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.POST);
    private static final Pattern AMBIGUA = Pattern.compile(
            "//|[;\\\\]|(?:^|/)\\.{1,2}(?:/|$)|[\\x00-\\x1f\\x7f\\ufffd]");
    private static final Pattern ESCAPE_RESERVADO = Pattern.compile(
            "%(?:2f|5c|25|3b|3f|23)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGO_PUBLICO_LECTURA = Pattern.compile("/api/payments/public/[0-9]+(?:/webpay)?");
    private static final Pattern PAGO_PUBLICO_ESCRITURA =
            Pattern.compile("/api/payments/public/[0-9]+/(?:confirm|verificar|cancelar)");
    private static final Pattern WEBHOOK_PAGO = Pattern.compile(
            "/api/payments/webhooks/(?i:mercadopago|khipu|webpay)");
    private static final Set<String> DOCUMENTOS = Set.of(
            "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config",
            "/v3/api-docs/ms-auth/portal", "/v3/api-docs/ms-auth/panel",
            "/v3/api-docs/ms-debt/portal", "/v3/api-docs/ms-debt/panel", "/v3/api-docs/ms-debt/integracion",
            "/v3/api-docs/ms-payments/portal", "/v3/api-docs/ms-payments/panel", "/v3/api-docs/ms-ai/portal");
    private static final Map<String, Set<HttpMethod>> OPERACIONES = Map.ofEntries(
            Map.entry("/api/auth/acceso", ESCRITURA), Map.entry("/api/auth/codigo", ESCRITURA),
            Map.entry("/api/auth/enlace", ESCRITURA), Map.entry("/api/auth/verify", ESCRITURA),
            Map.entry("/api/auth/refresh", ESCRITURA), Map.entry("/api/auth/logout", ESCRITURA),
            Map.entry("/api/auth/contacto/sesion", ESCRITURA), Map.entry("/api/me", LECTURA),
            Map.entry("/api/debts/mis-datos", Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.PATCH)),
            Map.entry("/api/debts/mis-datos/telefono", Set.of(HttpMethod.PATCH)),
            Map.entry("/api/debts/mis-datos/correo/verificacion", ESCRITURA),
            Map.entry("/api/debts/mis-datos/correo/confirmacion", ESCRITURA),
            Map.entry("/api/debts/mis-datos/correo/cancelacion", ESCRITURA),
            Map.entry("/api/debts/publico/correo/deshacer", ESCRITURA),
            Map.entry("/api/webhooks/resend", ESCRITURA),
            Map.entry("/api/payments/public/khipu/aviso", ESCRITURA),
            Map.entry("/api/payments/public/webpay/retorno", LECTURA_Y_POST),
            Map.entry("/api/payments/public/mercadopago/retorno", LECTURA_Y_POST),
            Map.entry("/api/payments/public/mercadopago/aviso", LECTURA_Y_POST),
            Map.entry("/api/ai/chat", ESCRITURA), Map.entry("/api/ai/salud", Set.of(HttpMethod.GET)));

    private static final Map<PathPattern, Set<HttpMethod>> OPERACIONES_PRIVADAS = operacionesPrivadas();

    private final boolean swagger;

    PoliticaRutasFilter(@Value("${SWAGGER_ENABLED:true}") boolean swagger) {
        this.swagger = swagger;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var request = exchange.getRequest();
        URI uri = request.getURI();
        String ruta = uri.getPath();
        if (ruta == null || !ruta.startsWith("/") || AMBIGUA.matcher(ruta).find()
                || ESCAPE_RESERVADO.matcher(uri.getRawPath()).find()) {
            return responder(exchange, HttpStatus.BAD_REQUEST);
        }
        Set<HttpMethod> permitidos = metodos(ruta, request.getPath().pathWithinApplication());
        if (permitidos.isEmpty()) return responder(exchange, HttpStatus.NOT_FOUND);
        boolean api = bajo(ruta, "/api");
        HttpMethod metodo = request.getMethod();
        if (permitidos.contains(metodo)) {
            return chain.filter(exchange);
        }
        Set<HttpMethod> allow = new HashSet<>(permitidos);
        allow.add(HttpMethod.OPTIONS);
        if (api && HttpMethod.OPTIONS.equals(metodo)) {
            if (CorsUtils.isPreFlightRequest(request)) {
                String solicitado = request.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD);
                if (permitidos.stream().noneMatch(permitido -> permitido.matches(solicitado))) {
                    return responder(exchange, HttpStatus.FORBIDDEN);
                }
                return chain.filter(exchange);
            }
            exchange.getResponse().getHeaders().setAllow(allow);
            return responder(exchange, HttpStatus.OK);
        }
        if (!api) allow.remove(HttpMethod.OPTIONS);
        exchange.getResponse().getHeaders().setAllow(allow);
        return responder(exchange, HttpStatus.METHOD_NOT_ALLOWED);
    }

    private Set<HttpMethod> metodos(String ruta, PathContainer path) {
        var operacion = OPERACIONES.get(ruta);
        if (operacion != null) return operacion;
        if (PAGO_PUBLICO_LECTURA.matcher(ruta).matches()) return LECTURA;
        if (PAGO_PUBLICO_ESCRITURA.matcher(ruta).matches() || WEBHOOK_PAGO.matcher(ruta).matches()) return ESCRITURA;
        if (bajo(ruta, "/api/debts/publico") || bajo(ruta, "/api/debts/mis-datos")
                || bajo(ruta, "/api/payments/public") || bajo(ruta, "/api/payments/webhooks")) return Set.of();
        if (ruta.equals("/actuator/health") || bajo(ruta, "/actuator/health/liveness")
                || bajo(ruta, "/actuator/health/readiness")) return LECTURA;
        if (swagger && (DOCUMENTOS.contains(ruta) || ruta.equals("/swagger-ui.html")
                || bajo(ruta, "/swagger-ui") || bajo(ruta, "/webjars/swagger-ui"))) return LECTURA;
        return OPERACIONES_PRIVADAS.entrySet().stream()
                .filter(operacionPrivada -> operacionPrivada.getKey().matches(path))
                .findFirst().map(Map.Entry::getValue).orElseGet(Set::of);
    }

    private static Map<PathPattern, Set<HttpMethod>> operacionesPrivadas() {
        // Contratos MVC de Auth, Debt y Payments. La autorización se resuelve en el servicio.
        var rutas = new LinkedHashMap<PathPattern, Set<HttpMethod>>();
        registrar(rutas, Set.of(HttpMethod.DELETE),
                "/api/claves/{id:[+-]?[0-9]+}");
        registrar(rutas, LECTURA,
                "/api/admin/auth/accesos",
                "/api/admin/auth/accesos/hoy",
                "/api/admin/auth/admins/historial",
                "/api/admin/auth/bitacora",
                "/api/admin/auth/deudores/{rut}/accesos",
                "/api/admin/auth/empresas/{rut}/historial",
                "/api/admin/auth/estado",
                "/api/admin/auth/reglas",
                "/api/admin/auth/sesiones",
                "/api/admin/debt/avisos",
                "/api/admin/debt/bitacora",
                "/api/admin/debt/campanas",
                "/api/admin/debt/comisiones",
                "/api/admin/debt/contacto/estado",
                "/api/admin/debt/deudas/{id:[+-]?[0-9]+}",
                "/api/admin/debt/deudores",
                "/api/admin/debt/deudores/{rut}",
                "/api/admin/debt/empresas/{rut}/historial",
                "/api/admin/debt/estado",
                "/api/admin/debt/reclamos",
                "/api/admin/debt/reclamos/resueltos",
                "/api/admin/debt/reglas",
                "/api/admin/debt/resumen",
                "/api/admin/debt/suscripciones",
                "/api/admin/payments/bitacora",
                "/api/admin/payments/deudores/{rut}/pagos",
                "/api/admin/payments/estado",
                "/api/admin/payments/operacion",
                "/api/admin/payments/pagos",
                "/api/admin/payments/pagos/{id:[+-]?[0-9]+}",
                "/api/admin/payments/reglas",
                "/api/admin/payments/resumen",
                "/api/analytics/comision",
                "/api/analytics/summary",
                "/api/debts",
                "/api/debts/cartera/opciones",
                "/api/debts/cartera/plantilla",
                "/api/debts/en-riesgo",
                "/api/debts/pagos",
                "/api/debts/pagos/{id:[+-]?[0-9]+}/comprobante",
                "/api/debts/vencimientos",
                "/api/debts/{id:[+-]?[0-9]+}",
                "/api/debts/{id:[+-]?[0-9]+}/certificate",
                "/api/debts/{id:[+-]?[0-9]+}/simulate",
                "/api/payments",
                "/api/payments/devueltos",
                "/api/payments/para-devolver",
                "/api/payments/{id:[+-]?[0-9]+}",
                "/api/payments/{id:[+-]?[0-9]+}/historia",
                "/api/v1/cuenta");
        registrar(rutas, Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.PATCH),
                "/api/admin/debt/empresas/{rut}");
        registrar(rutas, LECTURA_Y_POST,
                "/api/admin/auth/admins",
                "/api/admin/auth/empresas/{rut}/personal",
                "/api/admin/debt/empresas",
                "/api/claves",
                "/api/debts/campanas",
                "/api/debts/mandatos");
        registrar(rutas, Set.of(HttpMethod.PATCH),
                "/api/admin/auth/personal/{id:[+-]?[0-9]+}");
        registrar(rutas, ESCRITURA,
                "/api/admin/auth/personal/{id:[+-]?[0-9]+}/deshabilitar",
                "/api/admin/auth/personal/{id:[+-]?[0-9]+}/habilitar",
                "/api/admin/auth/sesiones/{familia}/revocar",
                "/api/admin/debt/avisos/destinos/{suscripcion:[+-]?[0-9]+}/reintentar",
                "/api/admin/debt/avisos/{id:[+-]?[0-9]+}/reintentar",
                "/api/admin/debt/empresas/{rut}/reactivar",
                "/api/admin/debt/empresas/{rut}/suspender",
                "/api/admin/debt/suscripciones/{id:[+-]?[0-9]+}/activar",
                "/api/admin/debt/suscripciones/{id:[+-]?[0-9]+}/desactivar",
                "/api/admin/debt/suscripciones/{id:[+-]?[0-9]+}/probar",
                "/api/admin/debt/suscripciones/{id:[+-]?[0-9]+}/secreto",
                "/api/admin/payments/avisos/{id:[+-]?[0-9]+}/reintentar",
                "/api/admin/payments/cobros/{id:[+-]?[0-9]+}/liberar",
                "/api/admin/payments/pagos/{id:[+-]?[0-9]+}/verificar",
                "/api/admin/payments/uf",
                "/api/debts/campanas/{idExterno}/estado",
                "/api/debts/cartera",
                "/api/debts/cartera/revision",
                "/api/debts/mandatos/{id:[+-]?[0-9]+}/renovar",
                "/api/debts/mandatos/{id:[+-]?[0-9]+}/terminar",
                "/api/debts/{id:[+-]?[0-9]+}/codigo",
                "/api/debts/{id:[+-]?[0-9]+}/disputa",
                "/api/debts/{id:[+-]?[0-9]+}/disputa/resolucion",
                "/api/debts/{id:[+-]?[0-9]+}/repact",
                "/api/payments/checkout",
                "/api/payments/{id:[+-]?[0-9]+}/cancelar",
                "/api/payments/{id:[+-]?[0-9]+}/devolucion",
                "/api/v1/campanas",
                "/api/v1/carteras",
                "/api/v1/mandatos",
                "/api/v1/suscripciones");
        var ordenadas = new LinkedHashMap<PathPattern, Set<HttpMethod>>();
        rutas.entrySet().stream().sorted(Map.Entry.comparingByKey(PathPattern.SPECIFICITY_COMPARATOR))
                .forEachOrdered(ruta -> ordenadas.put(ruta.getKey(), ruta.getValue()));
        return java.util.Collections.unmodifiableMap(ordenadas);
    }

    private static void registrar(Map<PathPattern, Set<HttpMethod>> rutas, Set<HttpMethod> metodos,
                                  String... patrones) {
        for (String patron : patrones) {
            var ruta = PathPatternParser.defaultInstance.parse(patron);
            if (rutas.putIfAbsent(ruta, metodos) != null) {
                throw new IllegalStateException("Ruta duplicada: " + patron);
            }
        }
    }

    private static boolean bajo(String ruta, String prefijo) {
        return ruta.equals(prefijo) || ruta.startsWith(prefijo + "/");
    }

    private static Mono<Void> responder(ServerWebExchange exchange, HttpStatus status) {
        exchange.getResponse().setStatusCode(status);
        return exchange.getResponse().setComplete();
    }
}
