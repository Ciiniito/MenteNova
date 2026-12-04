package com.mentenova.service;

import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.cita.AccionesCitaDTO;
import com.mentenova.dto.cita.CitaDetalleDTO;
import com.mentenova.dto.cita.CitaEstadoDTO;
import com.mentenova.dto.cita.EventoHistorialDTO;
import com.mentenova.dto.cita.ReprogramarCitaDTO;
import com.mentenova.entity.Cita;
import com.mentenova.entity.Modalidad;
import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.repository.CitaConsultaRepository;
import com.mentenova.repository.CitaRepository;
import com.mentenova.repository.PagoRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CitaFlujoServiceTest {

    private static final UsuarioSesionDTO RECEPCION =
            new UsuarioSesionDTO(2L, "Rosa", "Rosa Huamán Quispe", "RH", "RECEPCIONISTA", "Recepcionista");
    private static final UsuarioSesionDTO ADMIN =
            new UsuarioSesionDTO(1L, "Ana", "Ana Torres", "AT", "ADMINISTRADOR", "Administrador");
    private static final UsuarioSesionDTO PSICOLOGO =
            new UsuarioSesionDTO(3L, "Diego", "Diego Ramos Chávez", "DR", "PSICOLOGO", "Psicólogo");

    private static final Map<String, Short> ESTADOS = Map.of("PENDIENTE", (short) 1, "CONFIRMADA", (short) 2,
            "ATENDIDA", (short) 3, "CANCELADA", (short) 4, "REPROGRAMADA", (short) 5, "NO_ASISTIO", (short) 6);

    private static final LocalDate HOY = LocalDate.of(2026, 10, 30);
    private static final LocalDate MANANA = HOY.plusDays(1);
    private static final Long ID = 600L;

    @Mock
    private CitaRepository citas;

    @Mock
    private CitaConsultaRepository consultas;

    @Mock
    private DisponibilidadService disponibilidad;

    @Mock
    private PagoRepository pagos;

    @Mock
    private AccesoPsicologoService acceso;

    private CitaService servicio;

    @BeforeEach
    void crearServicio() {
        Clock reloj = Clock.fixed(Instant.parse("2026-10-30T15:00:00Z"), ZoneId.of("America/Lima"));
        servicio = new CitaService(citas, consultas, disponibilidad, pagos, acceso,
                new MetricasNegocio(new SimpleMeterRegistry()), reloj);
        ESTADOS.forEach((codigo, id) -> lenient().when(consultas.idEstado(codigo)).thenReturn(Optional.of(id)));
    }

    @Test
    void confirmaUnaCitaPendienteYLoAnotaEnElHistorial() {
        cita("PENDIENTE", MANANA, "09:00", "10:00");

        servicio.confirmar(RECEPCION, ID);

        verify(consultas).actualizarEstado(ID, (short) 2);
        EventoHistorialDTO evento = historialRegistrado();
        assertThat(evento.tipoEvento()).isEqualTo("CONFIRMADA");
        assertThat(evento.idEstadoAnterior()).isEqualTo((short) 1);
        assertThat(evento.idEstadoNuevo()).isEqualTo((short) 2);
        assertThat(evento.idUsuario()).isEqualTo(2L);
    }

    @Test
    void soloSeConfirmanCitasPendientes() {
        cita("CANCELADA", MANANA, "09:00", "10:00");

        assertThatThrownBy(() -> servicio.confirmar(RECEPCION, ID))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores())
                        .containsEntry("general", "Solo se confirman citas pendientes. Esta cita está cancelada."));
        verify(consultas, never()).actualizarEstado(anyLong(), anyShort());
    }

    @Test
    void cancelarExigeUnMotivoDeAlMenosCincoCaracteres() {
        assertThatThrownBy(() -> servicio.cancelar(RECEPCION, ID, "  no "))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores())
                        .containsEntry("motivo", "Indica el motivo para cancelar la cita (mínimo 5 caracteres)."));
        verify(consultas, never()).bloquear(any());
    }

    @Test
    void elMotivoNoPuedeContenerDatosClinicos() {
        assertThatThrownBy(() -> servicio.cancelar(RECEPCION, ID, "Cambio de medicación del paciente"))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores())
                        .containsEntry("motivo", ValidadorDatosClinicos.MENSAJE));
    }

    @Test
    void cancelaUnaCitaPendienteYAnulaSusPagosPendientes() {
        cita("PENDIENTE", MANANA, "09:00", "10:00");
        when(pagos.anularPendientes(ID)).thenReturn(1);

        servicio.cancelar(RECEPCION, ID, "  Paciente viaja fuera de Lima ");

        verify(consultas).actualizarEstado(ID, (short) 4);
        verify(pagos).anularPendientes(ID);
        EventoHistorialDTO evento = historialRegistrado();
        assertThat(evento.tipoEvento()).isEqualTo("CANCELADA");
        assertThat(evento.motivo()).isEqualTo("Paciente viaja fuera de Lima");
    }

    @Test
    void unaCitaConfirmadaQueYaEmpezoNoSeCancela() {
        cita("CONFIRMADA", HOY, "09:30", "10:30");

        assertThatThrownBy(() -> servicio.cancelar(RECEPCION, ID, "Paciente avisó tarde"))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores().get("general"))
                        .startsWith("La cita ya empezó"));
    }

    @Test
    void unaCitaAtendidaNoVuelveAtras() {
        cita("ATENDIDA", HOY.minusDays(1), "09:00", "10:00");

        assertThatThrownBy(() -> servicio.cancelar(ADMIN, ID, "Intento de reversión"))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores())
                        .containsEntry("general", "No se puede cancelar una cita atendida."));
        verify(consultas, never()).actualizarEstado(anyLong(), anyShort());
    }

    @Test
    void siElTriggerDeLaBaseRechazaElCambioSeMuestraUnMensajeGenerico() {
        cita("PENDIENTE", MANANA, "09:00", "10:00");
        doThrow(new DataIntegrityViolationException("La cita esta en estado final"))
                .when(consultas).actualizarEstado(ID, (short) 4);

        assertThatThrownBy(() -> servicio.cancelar(RECEPCION, ID, "Paciente viaja fuera de Lima"))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores().get("general"))
                        .isEqualTo("No se pudo cambiar el estado de la cita. Actualiza la página e intenta nuevamente."));
        verify(consultas, never()).registrarHistorial(any());
    }

    @Test
    void reprogramarCreaUnaNuevaCitaYEnlazaAmbosHistoriales() {
        cita("CONFIRMADA", MANANA, "09:00", "10:00");
        when(consultas.pacienteTieneCruce(5L, MANANA.plusDays(1), LocalTime.of(10, 0), LocalTime.of(11, 0)))
                .thenReturn(false);
        when(citas.saveAndFlush(any(Cita.class))).thenAnswer(invocacion -> {
            Cita nueva = invocacion.getArgument(0);
            nueva.setId(601L);
            return nueva;
        });
        when(pagos.transferirActivos(ID, 601L)).thenReturn(1);

        Long nueva = servicio.reprogramar(RECEPCION, ID,
                reprogramacion(MANANA.plusDays(1), "10:00", "11:00", "Paciente solicita cambio"));

        assertThat(nueva).isEqualTo(601L);
        InOrder orden = inOrder(consultas, disponibilidad, citas, pagos);
        orden.verify(consultas).actualizarEstado(ID, (short) 5);
        orden.verify(disponibilidad).validarParaReserva(1L, MANANA.plusDays(1), LocalTime.of(10, 0),
                LocalTime.of(11, 0), Modalidad.PRESENCIAL);
        orden.verify(citas).saveAndFlush(any(Cita.class));
        orden.verify(pagos).transferirActivos(ID, 601L);

        ArgumentCaptor<Cita> guardada = ArgumentCaptor.forClass(Cita.class);
        verify(citas).saveAndFlush(guardada.capture());
        assertThat(guardada.getValue().getIdEstadoCita()).isEqualTo((short) 2);
        assertThat(guardada.getValue().getIdPaciente()).isEqualTo(5L);
        assertThat(guardada.getValue().getObservacion()).isEqualTo("Reprogramada desde la cita #600.");

        ArgumentCaptor<EventoHistorialDTO> eventos = ArgumentCaptor.forClass(EventoHistorialDTO.class);
        verify(consultas, times(2)).registrarHistorial(eventos.capture());
        EventoHistorialDTO original = eventos.getAllValues().get(0);
        EventoHistorialDTO creada = eventos.getAllValues().get(1);
        assertThat(original.idCita()).isEqualTo(ID);
        assertThat(original.tipoEvento()).isEqualTo("REPROGRAMADA");
        assertThat(original.fechaAnterior()).isEqualTo(MANANA);
        assertThat(original.fechaNueva()).isEqualTo(MANANA.plusDays(1));
        assertThat(original.motivo()).isEqualTo("Paciente solicita cambio (nueva cita #601)");
        assertThat(creada.idCita()).isEqualTo(601L);
        assertThat(creada.tipoEvento()).isEqualTo("CREADA");
        assertThat(creada.motivo()).isEqualTo("Reprogramación de la cita #600");
    }

    @Test
    void noSeReprogramaAlMismoHorario() {
        cita("PENDIENTE", MANANA, "09:00", "10:00");

        assertThatThrownBy(() -> servicio.reprogramar(RECEPCION, ID,
                reprogramacion(MANANA, "09:00", "10:00", "Sin cambios reales")))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores())
                        .containsEntry("horaInicio", "Elige un horario distinto al actual."));
        verify(consultas, never()).actualizarEstado(anyLong(), anyShort());
    }

    @Test
    void noSeReprogramaAUnHorarioSinDisponibilidad() {
        cita("PENDIENTE", MANANA, "09:00", "10:00");
        doThrow(new IllegalArgumentException("El intervalo solicitado ya no está disponible."))
                .when(disponibilidad).validarParaReserva(1L, MANANA, LocalTime.of(15, 0), LocalTime.of(16, 0),
                        Modalidad.PRESENCIAL);

        assertThatThrownBy(() -> servicio.reprogramar(RECEPCION, ID,
                reprogramacion(MANANA, "15:00", "16:00", "Paciente pide la tarde")))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores())
                        .containsKey("horaInicio"));
        verify(citas, never()).saveAndFlush(any());
        verify(pagos, never()).transferirActivos(anyLong(), anyLong());
    }

    @Test
    void reprogramarExigeMotivo() {
        assertThatThrownBy(() -> servicio.reprogramar(RECEPCION, ID, reprogramacion(MANANA, "11:00", "12:00", "")))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores())
                        .containsKey("motivo"));
        verify(consultas, never()).bloquear(any());
    }

    @Test
    void elPsicologoRegistraLaAsistenciaDeSuPropiaCita() {
        cita("CONFIRMADA", HOY, "09:00", "09:50");
        when(acceso.propio()).thenReturn(1L);

        servicio.registrarAtencion(PSICOLOGO, ID, true, "Llegó puntual");

        verify(consultas).actualizarEstado(ID, (short) 3);
        verify(consultas).guardarAtencion(ID, true, "Llegó puntual");
    }

    @Test
    void unPsicologoNoRegistraCitasDeOtroProfesional() {
        cita("CONFIRMADA", HOY, "09:00", "09:50");
        when(acceso.propio()).thenReturn(2L);

        assertThatThrownBy(() -> servicio.registrarAtencion(PSICOLOGO, ID, true, null))
                .isInstanceOf(AccessDeniedException.class);
        verify(consultas, never()).actualizarEstado(anyLong(), anyShort());
    }

    @Test
    void laAsistenciaSeRegistraDesdeLaHoraDeInicio() {
        cita("CONFIRMADA", HOY, "11:00", "12:00");

        assertThatThrownBy(() -> servicio.registrarAtencion(RECEPCION, ID, false, null))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores().get("general"))
                        .isEqualTo("La atención se registra a partir de la hora de inicio de la cita."));
    }

    @Test
    void laAsistenciaSoloSeRegistraEnCitasConfirmadas() {
        cita("ATENDIDA", HOY, "08:00", "09:00");

        assertThatThrownBy(() -> servicio.registrarAtencion(RECEPCION, ID, false, null))
                .isInstanceOf(ValidacionCitaException.class);
        verify(consultas, never()).guardarAtencion(anyLong(), anyBoolean(), any());
    }

    @Test
    void elAdministradorCorrigeUnaAsistenciaMalRegistradaConMotivo() {
        cita("ATENDIDA", HOY.minusDays(1), "09:00", "10:00");

        servicio.corregirAtencion(ADMIN, ID, false, "El paciente no llegó, error de registro");

        verify(consultas).actualizarEstado(ID, (short) 6);
        verify(consultas).corregirAtencion(ID, false);
        EventoHistorialDTO evento = historialRegistrado();
        assertThat(evento.tipoEvento()).isEqualTo("CAMBIO_ESTADO");
        assertThat(evento.motivo()).isEqualTo("Corrección autorizada: El paciente no llegó, error de registro");
    }

    @Test
    void laCorreccionSoloAplicaAAtendidasOInasistencias() {
        cita("CONFIRMADA", HOY.minusDays(1), "09:00", "10:00");

        assertThatThrownBy(() -> servicio.corregirAtencion(ADMIN, ID, true, "Corrección de prueba"))
                .isInstanceOf(ValidacionCitaException.class);
        verify(consultas, never()).corregirAtencion(anyLong(), anyBoolean());
    }

    @Test
    void lasAccionesDisponiblesDependenDelEstadoYDelRol() {
        CitaDetalleDTO confirmadaPasada = detalle("CONFIRMADA", HOY, "08:00", "09:00");
        CitaDetalleDTO atendida = detalle("ATENDIDA", HOY.minusDays(1), "08:00", "09:00");

        AccionesCitaDTO recepcion = servicio.acciones(RECEPCION, confirmadaPasada, List.of());
        AccionesCitaDTO recepcionAtendida = servicio.acciones(RECEPCION, atendida, List.of());
        AccionesCitaDTO adminAtendida = servicio.acciones(ADMIN, atendida, List.of());

        assertThat(recepcion.registrarAtencion()).isTrue();
        assertThat(recepcion.cancelar()).isFalse();
        assertThat(recepcion.reprogramar()).isFalse();
        assertThat(recepcionAtendida.corregirAtencion()).isFalse();
        assertThat(recepcionAtendida.cancelar()).isFalse();
        assertThat(adminAtendida.corregirAtencion()).isTrue();
        assertThat(adminAtendida.anularPagos()).isTrue();
    }

    private void cita(String estado, LocalDate fecha, String inicio, String fin) {
        when(consultas.bloquear(ID)).thenReturn(Optional.of(new CitaEstadoDTO(ID, 5L, 1L, ESTADOS.get(estado),
                estado, fecha, LocalTime.parse(inicio), LocalTime.parse(fin), "PRESENCIAL", "Primera consulta")));
    }

    private static CitaDetalleDTO detalle(String estado, LocalDate fecha, String inicio, String fin) {
        return new CitaDetalleDTO(ID, 5L, "María González Pérez", "70000001", 1L, "Diego Ramos Chávez", fecha,
                LocalTime.parse(inicio), LocalTime.parse(fin), "PRESENCIAL", estado, estado, null, null,
                "Rosa Huamán Quispe", LocalDateTime.of(2026, 10, 1, 9, 0));
    }

    private static ReprogramarCitaDTO reprogramacion(LocalDate fecha, String inicio, String fin, String motivo) {
        ReprogramarCitaDTO form = new ReprogramarCitaDTO();
        form.setFecha(fecha);
        form.setHoraInicio(LocalTime.parse(inicio));
        form.setHoraFin(LocalTime.parse(fin));
        form.setModalidad(Modalidad.PRESENCIAL);
        form.setMotivo(motivo);
        return form;
    }

    private EventoHistorialDTO historialRegistrado() {
        ArgumentCaptor<EventoHistorialDTO> evento = ArgumentCaptor.forClass(EventoHistorialDTO.class);
        verify(consultas).registrarHistorial(evento.capture());
        return evento.getValue();
    }
}
