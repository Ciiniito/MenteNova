package com.mentenova.dto.auditoria;

import java.time.LocalDateTime;

public record AuditoriaFilaDTO(
        Long id,
        LocalDateTime fecha,
        String usuario,
        String entidad,
        Long idEntidad,
        String accion,
        String valorAnterior,
        String valorNuevo) {
}
