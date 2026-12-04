package com.mentenova.dto.auditoria;

import java.time.LocalDate;

public record FiltroAuditoriaDTO(LocalDate desde, LocalDate hasta, String entidad, String accion, Long idEntidad) {
}
