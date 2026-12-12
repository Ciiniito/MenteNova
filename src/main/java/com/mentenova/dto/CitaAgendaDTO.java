package com.mentenova.dto;
import java.time.*;
public record CitaAgendaDTO(Long id, LocalDate fecha, LocalTime inicio, LocalTime fin,
        String paciente, String psicologo, String modalidad, String estado, String estadoNombre) {
    public boolean admiteAtencion(LocalDateTime ahora) {
        return "CONFIRMADA".equals(estado) && !LocalDateTime.of(fecha, inicio).isAfter(ahora);
    }
}
