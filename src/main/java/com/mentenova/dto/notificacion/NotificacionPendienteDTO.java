package com.mentenova.dto.notificacion;

public record NotificacionPendienteDTO(Long id, Long idCita, String canal, String destinatario, String mensaje) {
}
