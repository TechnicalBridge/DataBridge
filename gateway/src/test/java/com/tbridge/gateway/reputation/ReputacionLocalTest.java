package com.tbridge.gateway.reputation;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static com.tbridge.gateway.reputation.ReputacionLocal.Motivo.*;
import static org.junit.jupiter.api.Assertions.*;

class ReputacionLocalTest {
    @Test
    void caducidadRevocacionYFuenteNoDisponible() throws Exception {
        var reloj = new Clock() {
            Instant ahora = Instant.EPOCH;
            public Instant instant() { return ahora; }
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zona) { return Clock.fixed(ahora, zona); }
        };
        var modelo = new ReputacionLocal(reloj, 1);
        var origen = InetAddress.ofLiteral("192.0.2.9");
        var otro = InetAddress.ofLiteral("2001:db8::9");
        assertEquals(ORIGEN_DESCONOCIDO, modelo.evaluar(null));
        assertEquals(FUENTE_NO_VIGENTE, modelo.evaluar(origen));
        var vencimiento = Instant.EPOCH.plusSeconds(10);
        var entrada = Instant.EPOCH.plusSeconds(4);
        assertTrue(modelo.actualizar(1, vencimiento, Map.of(origen, entrada)));
        assertEquals(COINCIDENCIA, modelo.evaluar(origen));
        assertFalse(modelo.actualizar(2, vencimiento, Map.of(origen, entrada, otro, entrada)));
        assertFalse(modelo.actualizar(1, vencimiento, Map.of()));
        assertEquals(COINCIDENCIA, modelo.evaluar(origen));

        reloj.ahora = entrada;
        assertEquals(SIN_COINCIDENCIA, modelo.evaluar(origen));
        assertTrue(modelo.actualizar(2, vencimiento, Map.of(otro, vencimiento)));
        assertEquals(COINCIDENCIA, modelo.evaluar(otro));
        assertTrue(modelo.actualizar(3, vencimiento, Map.of()));
        assertEquals(SIN_COINCIDENCIA, modelo.evaluar(otro));

        reloj.ahora = vencimiento;
        assertFalse(modelo.actualizar(4, vencimiento, Map.of(origen, entrada)));
        assertEquals(FUENTE_NO_VIGENTE, modelo.evaluar(origen));
    }
}

