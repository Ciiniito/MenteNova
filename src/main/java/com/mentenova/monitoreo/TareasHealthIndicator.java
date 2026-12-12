package com.mentenova.monitoreo;

import com.mentenova.tareas.EjecucionTarea;
import com.mentenova.tareas.RegistroEjecuciones;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Component("tareas")
public class TareasHealthIndicator implements HealthIndicator {

    private final RegistroEjecuciones registro;

    public TareasHealthIndicator(RegistroEjecuciones registro) {
        this.registro = registro;
    }

    @Override
    public Health health() {
        Map<String, Object> detalle = new LinkedHashMap<>();
        boolean algunError = false;
        for (Map.Entry<String, Optional<EjecucionTarea>> entrada : registro.resumen().entrySet()) {
            if (entrada.getValue().isEmpty()) {
                detalle.put(entrada.getKey(), Map.of("estado", "SIN_EJECUTAR"));
                continue;
            }
            EjecucionTarea e = entrada.getValue().get();
            algunError |= !e.exito();
            Map<String, Object> datos = new LinkedHashMap<>();
            datos.put("estado", e.exito() ? "OK" : "ERROR");
            datos.put("ultimaEjecucion", e.inicio().toString());
            datos.put("duracionMs", e.duracionMs());
            datos.put("resultado", e.detalle());
            detalle.put(entrada.getKey(), datos);
        }
        return Health.up().withDetail("conErrores", algunError).withDetails(detalle).build();
    }
}
