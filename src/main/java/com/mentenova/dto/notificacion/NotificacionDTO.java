package com.mentenova.dto.notificacion;

import java.time.LocalDateTime;

public record NotificacionDTO(
        Long id,
        Long idCita,
        String tipo,
        String canal,
        String estado,
        String destinatario,
        LocalDateTime fechaProgramada,
        LocalDateTime fechaEnvio) {
}
