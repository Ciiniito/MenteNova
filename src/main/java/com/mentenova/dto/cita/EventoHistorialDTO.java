package com.mentenova.dto.cita;

import java.time.LocalDate;
import java.time.LocalTime;

public record EventoHistorialDTO(
        Long idCita,
        Long idUsuario,
        String tipoEvento,
        Short idEstadoAnterior,
        Short idEstadoNuevo,
        LocalDate fechaAnterior,
        LocalTime horaAnterior,
        LocalDate fechaNueva,
        LocalTime horaNueva,
        String motivo) {

    public static EventoHistorialDTO cambioEstado(Long idCita, Long idUsuario, String tipoEvento,
                                                  Short idEstadoAnterior, Short idEstadoNuevo, String motivo) {
        return new EventoHistorialDTO(idCita, idUsuario, tipoEvento, idEstadoAnterior, idEstadoNuevo,
                null, null, null, null, motivo);
    }
}
