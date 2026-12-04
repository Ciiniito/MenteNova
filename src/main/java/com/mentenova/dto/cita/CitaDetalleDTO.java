package com.mentenova.dto.cita;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

public record CitaDetalleDTO(
        Long id,
        Long idPaciente,
        String paciente,
        String documentoPaciente,
        Long idPsicologo,
        String psicologo,
        LocalDate fecha,
        LocalTime horaInicio,
        LocalTime horaFin,
        String modalidad,
        String estadoCodigo,
        String estadoNombre,
        String motivoAdministrativo,
        String observacion,
        String creadoPor,
        LocalDateTime fechaCreacion) {

    public LocalDateTime inicio() {
        return LocalDateTime.of(fecha, horaInicio);
    }

    public LocalDateTime fin() {
        return LocalDateTime.of(fecha, horaFin);
    }
}
