package com.mentenova.service;

import com.mentenova.dto.notificacion.NotificacionPendienteDTO;

public interface Notificador {

    void enviar(NotificacionPendienteDTO notificacion);
}
