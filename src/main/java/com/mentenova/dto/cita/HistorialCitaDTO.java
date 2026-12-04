package com.mentenova.dto.cita;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

public record HistorialCitaDTO(
        LocalDateTime fechaEvento,
        String tipoEvento,
        String estadoAnterior,
        String estadoNuevo,
        LocalDate fechaAnterior,
        LocalTime horaAnterior,
        LocalDate fechaNueva,
        LocalTime horaNueva,
        String motivo,
        String usuario) {
}
