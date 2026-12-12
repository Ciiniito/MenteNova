package com.mentenova.tareas;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(name = "app.tareas.habilitadas", havingValue = "true", matchIfMissing = true)
public class TareasProgramadas {

    public static final String RECORDATORIOS = "recordatorios";
    public static final String CITAS_VENCIDAS = "citas-vencidas";
    public static final List<String> TAREAS = List.of(RECORDATORIOS, CITAS_VENCIDAS);

    private final EjecutorTareas ejecutor;

    public TareasProgramadas(EjecutorTareas ejecutor) {
        this.ejecutor = ejecutor;
    }

    @Scheduled(cron = "${app.tareas.recordatorios.cron:0 */15 * * * *}", zone = "${app.timezone:America/Lima}")
    public void recordatorios() {
        ejecutor.ejecutar(RECORDATORIOS, "planificador");
    }

    @Scheduled(cron = "${app.tareas.citas-vencidas.cron:0 30 0 * * *}", zone = "${app.timezone:America/Lima}")
    public void citasVencidas() {
        ejecutor.ejecutar(CITAS_VENCIDAS, "planificador");
    }
}
