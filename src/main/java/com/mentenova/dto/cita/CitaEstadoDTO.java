package com.mentenova.dto.cita;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

public record CitaEstadoDTO(
        Long id,
        Long idPaciente,
        Long idPsicologo,
        Short idEstado,
        String estado,
        LocalDate fecha,
        LocalTime horaInicio,
        LocalTime horaFin,
        String modalidad,
        String motivoAdministrativo) {

    public LocalDateTime inicio() {
        return LocalDateTime.of(fecha, horaInicio);
    }

    public LocalDateTime fin() {
        return LocalDateTime.of(fecha, horaFin);
    }
}
