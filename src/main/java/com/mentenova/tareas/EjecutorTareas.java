package com.mentenova.tareas;

import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.service.MantenimientoCitasService;
import com.mentenova.service.RecordatorioService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.function.Supplier;

@Component
public class EjecutorTareas {

    private static final Logger log = LoggerFactory.getLogger("mentenova.tareas");

    private final RecordatorioService recordatorios;
    private final MantenimientoCitasService mantenimiento;
    private final RegistroEjecuciones registro;
    private final MetricasNegocio metricas;
    private final Clock reloj;

    public EjecutorTareas(RecordatorioService recordatorios, MantenimientoCitasService mantenimiento,
                          RegistroEjecuciones registro, MetricasNegocio metricas, Clock reloj) {
        this.recordatorios = recordatorios;
        this.mantenimiento = mantenimiento;
        this.registro = registro;
        this.metricas = metricas;
        this.reloj = reloj;
    }

    public EjecucionTarea ejecutar(String tarea, String origen) {
        return switch (tarea) {
            case TareasProgramadas.RECORDATORIOS -> ejecutar(tarea, origen, recordatorios::procesar);
            case TareasProgramadas.CITAS_VENCIDAS -> ejecutar(tarea, origen, mantenimiento::cerrarCitasVencidas);
            default -> throw new IllegalArgumentException("Tarea desconocida: " + tarea);
        };
    }

    EjecucionTarea ejecutar(String tarea, String origen, Supplier<?> trabajo) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        String requestIdPrevio = MDC.get("requestId");
        MDC.put("requestId", "tarea-" + id);
        MDC.put("tarea", tarea);
        LocalDateTime inicio = LocalDateTime.now(reloj);
        long comienzo = System.nanoTime();
        log.info("Inicio de tarea {} (origen: {})", tarea, origen);
        EjecucionTarea ejecucion;
        try {
            Object resultado = trabajo.get();
            long ms = Duration.ofNanos(System.nanoTime() - comienzo).toMillis();
            ejecucion = new EjecucionTarea(tarea, inicio, ms, true, String.valueOf(resultado), origen);
            log.info("Fin de tarea {} en {} ms: {}", tarea, ms, resultado);
        } catch (RuntimeException e) {
            long ms = Duration.ofNanos(System.nanoTime() - comienzo).toMillis();
            ejecucion = new EjecucionTarea(tarea, inicio, ms, false, e.getClass().getSimpleName() + ": " + e.getMessage(), origen);
            log.error("Error en la tarea {} tras {} ms", tarea, ms, e);
        } finally {
            if (requestIdPrevio == null) {
                MDC.remove("requestId");
            } else {
                MDC.put("requestId", requestIdPrevio);
            }
            MDC.remove("tarea");
        }
        registro.registrar(ejecucion);
        metricas.tarea(tarea, ejecucion.exito() ? "exito" : "error", Duration.ofMillis(ejecucion.duracionMs()));
        return ejecucion;
    }
}
