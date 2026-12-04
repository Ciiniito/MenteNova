package com.mentenova.service;

import com.mentenova.dto.cita.CitaEstadoDTO;
import com.mentenova.dto.cita.EventoHistorialDTO;
import com.mentenova.dto.notificacion.NotificacionPendienteDTO;
import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.repository.CitaConsultaRepository;
import com.mentenova.repository.NotificacionRepository;
import com.mentenova.repository.PagoRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TareasMantenimientoTest {

    private static final Clock RELOJ = Clock.fixed(Instant.parse("2026-10-30T15:00:00Z"), ZoneId.of("America/Lima"));

    @Mock
    private NotificacionRepository notificaciones;

    @Mock
    private Notificador notificador;

    @Mock
    private CitaConsultaRepository citas;

    @Mock
    private PagoRepository pagos;

    private final SimpleMeterRegistry registro = new SimpleMeterRegistry();

    @Test
    void generaRecordatoriosParaLasProximas24HorasYLosMarcaEnviados() {
        RecordatorioService servicio = new RecordatorioService(notificaciones, notificador,
                new MetricasNegocio(registro), RELOJ, 24);
        OffsetDateTime ahora = OffsetDateTime.now(RELOJ);
        NotificacionPendienteDTO primero = new NotificacionPendienteDTO(1L, 600L, "SISTEMA", null, "Recordatorio");
        NotificacionPendienteDTO segundo = new NotificacionPendienteDTO(2L, 601L, "EMAIL", "ana@x.pe", "Recordatorio");
        when(notificaciones.generarRecordatorios(ahora, ahora.plusHours(24), 24)).thenReturn(2);
        when(notificaciones.pendientesParaEnviar(ahora, RecordatorioService.LIMITE_POR_EJECUCION))
                .thenReturn(List.of(primero, segundo));

        RecordatorioService.Resultado resultado = servicio.procesar();

        assertThat(resultado.generados()).isEqualTo(2);
        assertThat(resultado.enviados()).isEqualTo(2);
        assertThat(resultado.errores()).isZero();
        verify(notificaciones).marcarEnviada(1L, ahora);
        verify(notificaciones).marcarEnviada(2L, ahora);
        assertThat(registro.get(MetricasNegocio.RECORDATORIOS).tag("resultado", "enviado").counter().count())
                .isEqualTo(2.0);
    }

    @Test
    void unFalloDeEnvioNoDetieneALosDemasRecordatorios() {
        RecordatorioService servicio = new RecordatorioService(notificaciones, notificador,
                new MetricasNegocio(registro), RELOJ, 24);
        NotificacionPendienteDTO falla = new NotificacionPendienteDTO(1L, 600L, "EMAIL", "a@x.pe", "Recordatorio");
        NotificacionPendienteDTO ok = new NotificacionPendienteDTO(2L, 601L, "EMAIL", "b@x.pe", "Recordatorio");
        when(notificaciones.pendientesParaEnviar(any(), any(Integer.class))).thenReturn(List.of(falla, ok));
        doThrow(new IllegalStateException("SMTP caído")).when(notificador).enviar(falla);

        RecordatorioService.Resultado resultado = servicio.procesar();

        assertThat(resultado.enviados()).isEqualTo(1);
        assertThat(resultado.errores()).isEqualTo(1);
        verify(notificaciones).marcarError(1L);
        verify(notificaciones).marcarEnviada(any(), any());
    }

    @Test
    void cancelaLasCitasPendientesVencidasConLaCuentaDelSistema() {
        MantenimientoCitasService servicio = new MantenimientoCitasService(citas, pagos,
                new MetricasNegocio(registro), RELOJ, 60);
        LocalDateTime limite = LocalDateTime.of(2026, 10, 30, 9, 0);
        CitaEstadoDTO vencida = new CitaEstadoDTO(500L, 5L, 1L, (short) 1, "PENDIENTE", LocalDate.of(2026, 10, 29),
                LocalTime.of(9, 0), LocalTime.of(10, 0), "PRESENCIAL", null);
        when(citas.idUsuarioSistema()).thenReturn(Optional.of(99L));
        when(citas.idEstado("CANCELADA")).thenReturn(Optional.of((short) 4));
        when(citas.bloquearPendientesVencidas(limite, MantenimientoCitasService.LIMITE_POR_EJECUCION))
                .thenReturn(List.of(vencida));
        when(citas.contarConfirmadasVencidas(limite)).thenReturn(2L);

        MantenimientoCitasService.Resultado resultado = servicio.cerrarCitasVencidas();

        assertThat(resultado.canceladas()).isEqualTo(1);
        assertThat(resultado.confirmadasSinCierre()).isEqualTo(2);
        verify(citas).registrarUsuarioAuditoria(99L);
        verify(citas).actualizarEstado(500L, (short) 4);
        verify(pagos).anularPendientes(500L);
        ArgumentCaptor<EventoHistorialDTO> evento = ArgumentCaptor.forClass(EventoHistorialDTO.class);
        verify(citas).registrarHistorial(evento.capture());
        assertThat(evento.getValue().idUsuario()).isEqualTo(99L);
        assertThat(evento.getValue().motivo()).isEqualTo(MantenimientoCitasService.MOTIVO);
    }

    @Test
    void lasCitasConfirmadasVencidasNoSeTocanSoloSeAvisan() {
        MantenimientoCitasService servicio = new MantenimientoCitasService(citas, pagos,
                new MetricasNegocio(registro), RELOJ, 60);
        when(citas.idUsuarioSistema()).thenReturn(Optional.of(99L));
        when(citas.idEstado("CANCELADA")).thenReturn(Optional.of((short) 4));
        when(citas.bloquearPendientesVencidas(any(), any(Integer.class))).thenReturn(List.of());
        when(citas.contarConfirmadasVencidas(any())).thenReturn(3L);

        MantenimientoCitasService.Resultado resultado = servicio.cerrarCitasVencidas();

        assertThat(resultado.canceladas()).isZero();
        assertThat(resultado.confirmadasSinCierre()).isEqualTo(3);
        verify(citas, never()).actualizarEstado(anyLong(), any());
    }

    @Test
    void sinLaCuentaTecnicaLaTareaFallaConUnMensajeClaro() {
        MantenimientoCitasService servicio = new MantenimientoCitasService(citas, pagos,
                new MetricasNegocio(registro), RELOJ, 60);
        when(citas.idUsuarioSistema()).thenReturn(Optional.empty());

        assertThatThrownBy(servicio::cerrarCitasVencidas)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sistema@mentenova.local");
    }
}
