package com.tbridge.gateway.reputation;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Modelo local de observación. El resultado nunca decide la admisión de HTTP. */
public final class ReputacionLocal {
    public enum Motivo { ORIGEN_DESCONOCIDO, FUENTE_NO_VIGENTE, SIN_COINCIDENCIA, COINCIDENCIA }
    private record Instantanea(long revision, Instant vence, Map<InetAddress, Instant> entradas) {}

    private final Clock reloj;
    private final int maximo;
    private volatile Instantanea actual = new Instantanea(-1, Instant.MIN, Map.of());

    public ReputacionLocal(Clock reloj, int maximo) {
        this.reloj = Objects.requireNonNull(reloj);
        if (maximo < 1) throw new IllegalArgumentException("Capacidad inválida");
        this.maximo = maximo;
    }

    /** Sustitución atómica. Una entrada omitida queda revocada. */
    public synchronized boolean actualizar(long revision, Instant vence, Map<InetAddress, Instant> entradas) {
        if (revision <= actual.revision() || !vence.isAfter(reloj.instant()) || entradas.size() > maximo) {
            return false;
        }
        var copia = Map.copyOf(entradas);
        if (copia.size() > maximo) return false;
        actual = new Instantanea(revision, vence, copia);
        return true;
    }

    /** La señal apta para telemetría sólo contiene un motivo acotado. */
    public Motivo evaluar(InetAddress origenCanonico) {
        if (origenCanonico == null) return Motivo.ORIGEN_DESCONOCIDO;
        var datos = actual;
        Instant ahora = reloj.instant();
        if (!ahora.isBefore(datos.vence())) return Motivo.FUENTE_NO_VIGENTE;
        Instant vence = datos.entradas().get(origenCanonico);
        return vence != null && ahora.isBefore(vence) ? Motivo.COINCIDENCIA : Motivo.SIN_COINCIDENCIA;
    }
}
