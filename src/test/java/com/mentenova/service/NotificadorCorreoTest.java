package com.mentenova.service;

import com.mentenova.dto.notificacion.NotificacionPendienteDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificadorCorreoTest {

    private static final String MENSAJE = "MenteNova: le recordamos su cita del 05/12/2026 a las 09:00 (presencial).";

    @Mock
    private JavaMailSender correo;

    @Mock
    private ObjectProvider<JavaMailSender> proveedor;

    private NotificadorCorreo notificador() {
        when(proveedor.getIfAvailable()).thenReturn(correo);
        return new NotificadorCorreo(proveedor, "smtp.demo.pe", "citas@mentenova.pe");
    }

    @Test
    void enviaElRecordatorioAlCorreoDelPaciente() {
        notificador().enviar(new NotificacionPendienteDTO(1L, 600L, "CORREO", " ana@demo.pe ", MENSAJE));

        ArgumentCaptor<SimpleMailMessage> enviado = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(correo).send(enviado.capture());
        assertThat(enviado.getValue().getTo()).containsExactly("ana@demo.pe");
        assertThat(enviado.getValue().getFrom()).isEqualTo("citas@mentenova.pe");
        assertThat(enviado.getValue().getSubject()).isEqualTo(NotificadorCorreo.ASUNTO);
        assertThat(enviado.getValue().getText()).startsWith(MENSAJE);
    }

    @Test
    void sinCorreoDelPacienteNoSeEnviaNada() {
        notificador().enviar(new NotificacionPendienteDTO(1L, 600L, "SISTEMA", null, MENSAJE));

        verify(correo, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void siElServidorDeCorreoFallaLaExcepcionLlegaALaTarea() {
        NotificadorCorreo notificador = notificador();
        doThrow(new MailSendException("SMTP no disponible")).when(correo).send(any(SimpleMailMessage.class));

        assertThatThrownBy(() -> notificador.enviar(new NotificacionPendienteDTO(1L, 600L, "CORREO", "ana@demo.pe", MENSAJE)))
                .isInstanceOf(MailSendException.class);
    }

    @Test
    void sinServidorORemitenteLaAplicacionNoArrancaEnModoCorreo() {
        when(proveedor.getIfAvailable()).thenReturn(correo);

        assertThatThrownBy(() -> new NotificadorCorreo(proveedor, "", "citas@mentenova.pe"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MAIL_HOST");
        assertThatThrownBy(() -> new NotificadorCorreo(proveedor, "smtp.demo.pe", " "))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MAIL_FROM");
    }
}
