package com.mentenova.service;

import com.mentenova.dto.notificacion.NotificacionPendienteDTO;
import com.mentenova.util.Enmascarar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.notificaciones.modo", havingValue = "correo")
public class NotificadorCorreo implements Notificador {

    private static final Logger log = LoggerFactory.getLogger("mentenova.notificaciones");
    static final String ASUNTO = "Recordatorio de su cita en MenteNova";

    private final JavaMailSender correo;
    private final String remitente;

    public NotificadorCorreo(ObjectProvider<JavaMailSender> correo,
                             @Value("${spring.mail.host:}") String servidor,
                             @Value("${app.notificaciones.remitente:}") String remitente) {
        this.correo = correo.getIfAvailable();
        this.remitente = remitente == null ? "" : remitente.strip();
        if (this.correo == null || servidor == null || servidor.isBlank()) {
            throw new IllegalStateException("app.notificaciones.modo=correo necesita el servidor de correo: "
                    + "define MAIL_HOST (y MAIL_PORT, MAIL_USERNAME, MAIL_PASSWORD si el servidor los exige).");
        }
        if (this.remitente.isEmpty()) {
            throw new IllegalStateException("app.notificaciones.modo=correo necesita el remitente: define MAIL_FROM.");
        }
    }

    @Override
    public void enviar(NotificacionPendienteDTO notificacion) {
        String destinatario = notificacion.destinatario();
        if (!"CORREO".equals(notificacion.canal()) || destinatario == null || destinatario.isBlank()) {
            log.info("Recordatorio sin correo de destino, queda como aviso interno notificacion={} cita={}",
                    notificacion.id(), notificacion.idCita());
            return;
        }
        SimpleMailMessage mensaje = new SimpleMailMessage();
        mensaje.setFrom(remitente);
        mensaje.setTo(destinatario.strip());
        mensaje.setSubject(ASUNTO);
        mensaje.setText(notificacion.mensaje() + "\n\nEste es un mensaje automático, por favor no lo responda.");
        correo.send(mensaje);
        log.info("Recordatorio enviado por correo notificacion={} cita={} destinatario={}", notificacion.id(),
                notificacion.idCita(), Enmascarar.correo(destinatario));
    }
}
