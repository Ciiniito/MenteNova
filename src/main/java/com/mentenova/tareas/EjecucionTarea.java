package com.mentenova.tareas;

import java.time.LocalDateTime;

public record EjecucionTarea(
        String tarea,
        LocalDateTime inicio,
        long duracionMs,
        boolean exito,
        String detalle,
        String origen) {
}
