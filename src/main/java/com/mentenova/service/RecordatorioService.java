package com.mentenova.service;

import com.mentenova.dto.notificacion.NotificacionPendienteDTO;
import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.repository.NotificacionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;

@Service
public class RecordatorioService {

    private static final Logger log = LoggerFactory.getLogger(RecordatorioService.class);
    static final int LIMITE_POR_EJECUCION = 200;

    private final NotificacionRepository notificaciones;
    private final Notificador notificador;
    private final MetricasNegocio metricas;
    private final Clock reloj;
    private final int horasAnticipacion;

    public RecordatorioService(NotificacionRepository notificaciones, Notificador notificador, MetricasNegocio metricas,
                               Clock reloj,
                               @Value("${app.tareas.recordatorios.horas-anticipacion:24}") int horasAnticipacion) {
        this.notificaciones = notificaciones;
        this.notificador = notificador;
        this.metricas = metricas;
        this.reloj = reloj;
        this.horasAnticipacion = horasAnticipacion;
    }

    public record Resultado(int generados, int enviados, int errores, int cancelados) {
        @Override
        public String toString() {
            return "generados=" + generados + " enviados=" + enviados + " errores=" + errores + " cancelados=" + cancelados;
        }
    }

    @Transactional
    public Resultado procesar() {
        OffsetDateTime ahora = OffsetDateTime.now(reloj);
        int generados = notificaciones.generarRecordatorios(ahora, ahora.plusHours(horasAnticipacion), horasAnticipacion);
        int cancelados = notificaciones.cancelarDeCitasNoConfirmadas();
        int enviados = 0;
        int errores = 0;
        for (NotificacionPendienteDTO pendiente : notificaciones.pendientesParaEnviar(ahora, LIMITE_POR_EJECUCION)) {
            try {
                notificador.enviar(pendiente);
                notificaciones.marcarEnviada(pendiente.id(), ahora);
                enviados++;
            } catch (RuntimeException e) {
                notificaciones.marcarError(pendiente.id());
                errores++;
                log.warn("No se pudo enviar el recordatorio {} de la cita {}: {}", pendiente.id(), pendiente.idCita(),
                        e.getMessage());
            }
        }
        metricas.recordatorios("generado", generados);
        metricas.recordatorios("enviado", enviados);
        metricas.recordatorios("error", errores);
        metricas.recordatorios("cancelado", cancelados);
        return new Resultado(generados, enviados, errores, cancelados);
    }
}
