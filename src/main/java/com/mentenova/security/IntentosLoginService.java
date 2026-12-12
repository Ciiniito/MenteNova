package com.mentenova.security;

import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.util.Enmascarar;
import io.micrometer.core.instrument.Metrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class IntentosLoginService {

    private static final Logger log = LoggerFactory.getLogger("mentenova.seguridad");
    private static final int MAXIMO_CORREOS = 10_000;

    private record Estado(int fallos, Instant primerFallo, Instant bloqueadoHasta) {
    }

    private final Map<String, Estado> estados = new ConcurrentHashMap<>();
    private final Clock reloj;
    private final int maxIntentos;
    private final Duration bloqueo;

    public IntentosLoginService(Clock reloj,
                                @Value("${app.seguridad.login.max-intentos:5}") int maxIntentos,
                                @Value("${app.seguridad.login.minutos-bloqueo:15}") int minutosBloqueo) {
        this.reloj = reloj;
        this.maxIntentos = Math.max(1, maxIntentos);
        this.bloqueo = Duration.ofMinutes(Math.max(1, minutosBloqueo));
    }

    public boolean estaBloqueado(String correo) {
        Estado estado = estados.get(clave(correo));
        return estado != null && estado.bloqueadoHasta() != null && reloj.instant().isBefore(estado.bloqueadoHasta());
    }

    public void registrarFallo(String correo) {
        String clave = clave(correo);
        if (clave.isEmpty()) {
            return;
        }
        Instant ahora = reloj.instant();
        if (estados.size() >= MAXIMO_CORREOS) {
            limpiarVencidos(ahora);
        }
        Estado nuevo = estados.compute(clave, (k, actual) -> {
            if (actual != null && actual.bloqueadoHasta() != null) {
                return ahora.isBefore(actual.bloqueadoHasta()) ? actual : new Estado(1, ahora, null);
            }
            if (actual == null || ahora.isAfter(actual.primerFallo().plus(bloqueo))) {
                return new Estado(1, ahora, null);
            }
            int fallos = actual.fallos() + 1;
            return new Estado(fallos, actual.primerFallo(), fallos >= maxIntentos ? ahora.plus(bloqueo) : null);
        });
        if (ahora.plus(bloqueo).equals(nuevo.bloqueadoHasta())) {
            log.warn("Cuenta bloqueada temporalmente usuario={} fallos={} minutos={}", Enmascarar.correo(correo),
                    nuevo.fallos(), bloqueo.toMinutes());
            Metrics.counter(MetricasNegocio.LOGIN, "resultado", "bloqueado").increment();
        }
    }

    public void reiniciar(String correo) {
        estados.remove(clave(correo));
    }

    public int maxIntentos() {
        return maxIntentos;
    }

    public long minutosBloqueo() {
        return bloqueo.toMinutes();
    }

    private void limpiarVencidos(Instant ahora) {
        estados.values().removeIf(e -> e.bloqueadoHasta() != null
                ? ahora.isAfter(e.bloqueadoHasta())
                : ahora.isAfter(e.primerFallo().plus(bloqueo)));
    }

    private static String clave(String correo) {
        return correo == null ? "" : correo.strip().toLowerCase(Locale.ROOT);
    }
}
