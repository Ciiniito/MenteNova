package com.mentenova.service;

import com.mentenova.dto.notificacion.NotificacionPendienteDTO;
import com.mentenova.util.Enmascarar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.notificaciones.modo", havingValue = "simulado", matchIfMissing = true)
public class NotificadorSimulado implements Notificador {

    private static final Logger log = LoggerFactory.getLogger("mentenova.notificaciones");

    @Override
    public void enviar(NotificacionPendienteDTO notificacion) {
        log.info("Recordatorio enviado (simulado) notificacion={} cita={} canal={} destinatario={}",
                notificacion.id(), notificacion.idCita(), notificacion.canal(),
                Enmascarar.correo(notificacion.destinatario()));
    }
}
