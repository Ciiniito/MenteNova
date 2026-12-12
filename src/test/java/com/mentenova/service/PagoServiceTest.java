package com.mentenova.service;

import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.cita.CitaEstadoDTO;
import com.mentenova.dto.pago.FiltroPagoDTO;
import com.mentenova.dto.pago.PagoEstadoDTO;
import com.mentenova.dto.pago.PagoForm;
import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.repository.CitaConsultaRepository;
import com.mentenova.repository.PagoRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PagoServiceTest {

    private static final UsuarioSesionDTO RECEPCION =
            new UsuarioSesionDTO(2L, "Rosa", "Rosa Huamán Quispe", "RH", "RECEPCIONISTA", "Recepcionista");
    private static final UsuarioSesionDTO ADMIN =
            new UsuarioSesionDTO(1L, "Ana", "Ana Torres", "AT", "ADMINISTRADOR", "Administrador");
    private static final Long CITA = 600L;

    @Mock
    private PagoRepository pagos;

    @Mock
    private CitaConsultaRepository citas;

    private SimpleMeterRegistry registro;
    private PagoService servicio;

    @BeforeEach
    void crearServicio() {
        registro = new SimpleMeterRegistry();
        Clock reloj = Clock.fixed(Instant.parse("2026-11-15T15:00:00Z"), ZoneId.of("America/Lima"));
        servicio = new PagoService(pagos, citas, new MetricasNegocio(registro), reloj);
    }

    @Test
    void registraUnPagoEnEfectivoConMontoValido() {
        when(citas.bloquear(CITA)).thenReturn(Optional.of(cita("CONFIRMADA")));
        when(pagos.tienePagoActivo(CITA)).thenReturn(false);
        when(pagos.insertar(CITA, new BigDecimal("150.00"), "EFECTIVO", "PAGADO", null, 2L)).thenReturn(90L);

        Long id = servicio.registrar(RECEPCION, CITA, form("150", "efectivo", "PAGADO", null));

        assertThat(id).isEqualTo(90L);
        verify(citas).registrarUsuarioAuditoria(2L);
        assertThat(registro.get(MetricasNegocio.PAGOS).tag("estado", "PAGADO").counter().count()).isEqualTo(1.0);
    }

    @Test
    void aceptaMontoCeroParaSesionesSinCosto() {
        when(citas.bloquear(CITA)).thenReturn(Optional.of(cita("PENDIENTE")));
        when(pagos.tienePagoActivo(CITA)).thenReturn(false);
        when(pagos.insertar(CITA, new BigDecimal("0.00"), "OTRO", "PAGADO", null, 2L)).thenReturn(91L);

        assertThat(servicio.registrar(RECEPCION, CITA, form("0", "OTRO", "PAGADO", null))).isEqualTo(91L);
    }

    @Test
    void rechazaUnMontoNegativoSinTocarLaBase() {
        assertThatThrownBy(() -> servicio.registrar(RECEPCION, CITA, form("-0.01", "EFECTIVO", "PAGADO", null)))
                .isInstanceOfSatisfying(ValidacionPagoException.class, e ->
                        assertThat(e.getErrores()).containsEntry("monto", "El monto no puede ser negativo."));
        verifyNoInteractions(pagos, citas);
    }

    @Test
    void rechazaMontoVacioMasDeDosDecimalesYExcesivo() {
        assertThatThrownBy(() -> servicio.registrar(RECEPCION, CITA, form(null, "EFECTIVO", "PAGADO", null)))
                .isInstanceOfSatisfying(ValidacionPagoException.class, e ->
                        assertThat(e.getErrores()).containsEntry("monto", "Indica el monto."));
        assertThatThrownBy(() -> servicio.registrar(RECEPCION, CITA, form("10.555", "EFECTIVO", "PAGADO", null)))
                .isInstanceOfSatisfying(ValidacionPagoException.class, e ->
                        assertThat(e.getErrores()).containsEntry("monto", "Usa como máximo dos decimales."));
        assertThatThrownBy(() -> servicio.registrar(RECEPCION, CITA, form("100000000", "EFECTIVO", "PAGADO", null)))
                .isInstanceOfSatisfying(ValidacionPagoException.class, e ->
                        assertThat(e.getErrores()).containsEntry("monto", "El monto excede el máximo permitido."));
        verifyNoInteractions(pagos);
    }

    @Test
    void rechazaUnMedioDePagoFueraDelCatalogo() {
        assertThatThrownBy(() -> servicio.registrar(RECEPCION, CITA, form("100", "BITCOIN", "PAGADO", null)))
                .isInstanceOfSatisfying(ValidacionPagoException.class, e ->
                        assertThat(e.getErrores()).containsKey("medioPago"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"TARJETA", "TRANSFERENCIA", "YAPE", "PLIN"})
    void losMediosElectronicosExigenNumeroDeOperacionAlCobrar(String medio) {
        assertThatThrownBy(() -> servicio.registrar(RECEPCION, CITA, form("100", medio, "PAGADO", "  ")))
                .isInstanceOfSatisfying(ValidacionPagoException.class, e ->
                        assertThat(e.getErrores()).containsKey("numeroOperacion"));
    }

    @Test
    void unPagoPendienteConMedioElectronicoNoExigeOperacionTodavia() {
        when(citas.bloquear(CITA)).thenReturn(Optional.of(cita("CONFIRMADA")));
        when(pagos.tienePagoActivo(CITA)).thenReturn(false);
        when(pagos.insertar(CITA, new BigDecimal("120.00"), "YAPE", "PENDIENTE", null, 2L)).thenReturn(92L);

        assertThat(servicio.registrar(RECEPCION, CITA, form("120", "YAPE", "PENDIENTE", null))).isEqualTo(92L);
    }

    @Test
    void noSeCobranCitasCanceladasNiReprogramadas() {
        when(citas.bloquear(CITA)).thenReturn(Optional.of(cita("CANCELADA")));

        assertThatThrownBy(() -> servicio.registrar(RECEPCION, CITA, form("150", "EFECTIVO", "PAGADO", null)))
                .isInstanceOfSatisfying(ValidacionPagoException.class, e -> assertThat(e.mensaje())
                        .isEqualTo("No se registran pagos de citas canceladas o reprogramadas."));
        verify(pagos, never()).insertar(anyLong(), any(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void unaCitaSoloAdmiteUnPagoActivo() {
        when(citas.bloquear(CITA)).thenReturn(Optional.of(cita("ATENDIDA")));
        when(pagos.tienePagoActivo(CITA)).thenReturn(true);

        assertThatThrownBy(() -> servicio.registrar(RECEPCION, CITA, form("150", "EFECTIVO", "PAGADO", null)))
                .isInstanceOf(ValidacionPagoException.class);
        verify(pagos, never()).insertar(anyLong(), any(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void unaCitaInexistenteResponde404() {
        when(citas.bloquear(CITA)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servicio.registrar(RECEPCION, CITA, form("150", "EFECTIVO", "PAGADO", null)))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void cobrarUnPagoPendienteLoMarcaPagado() {
        when(pagos.bloquear(90L)).thenReturn(Optional.of(
                new PagoEstadoDTO(90L, CITA, new BigDecimal("120.00"), "YAPE", "PENDIENTE")));

        Long idCita = servicio.confirmar(RECEPCION, 90L, " 0045123 ");

        assertThat(idCita).isEqualTo(CITA);
        verify(pagos).marcarPagado(90L, "0045123");
    }

    @Test
    void noSeCobraDosVecesElMismoPago() {
        when(pagos.bloquear(90L)).thenReturn(Optional.of(
                new PagoEstadoDTO(90L, CITA, new BigDecimal("120.00"), "EFECTIVO", "PAGADO")));

        assertThatThrownBy(() -> servicio.confirmar(RECEPCION, 90L, null))
                .isInstanceOf(ValidacionPagoException.class);
        verify(pagos, never()).marcarPagado(anyLong(), any());
    }

    @Test
    void anularExigeMotivoYQuedaAuditado() {
        assertThatThrownBy(() -> servicio.anular(ADMIN, 90L, "no"))
                .isInstanceOfSatisfying(ValidacionPagoException.class, e ->
                        assertThat(e.getErrores()).containsKey("motivo"));
        when(pagos.bloquear(90L)).thenReturn(Optional.of(
                new PagoEstadoDTO(90L, CITA, new BigDecimal("150.00"), "EFECTIVO", "PAGADO")));

        Long idCita = servicio.anular(ADMIN, 90L, "Pago registrado por error");

        assertThat(idCita).isEqualTo(CITA);
        verify(pagos).anular(90L);
        verify(pagos).auditarAnulacion(1L, 90L, "Pago registrado por error");
    }

    @Test
    void elFiltroPorDefectoEsElMesEnCursoYOrdenaLasFechas() {
        FiltroPagoDTO porDefecto = servicio.filtro(null, null, null, null, null);
        FiltroPagoDTO invertido = servicio.filtro(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 1), "pagado",
                "nada", "  ");

        assertThat(porDefecto.desde()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(porDefecto.hasta()).isEqualTo(LocalDate.of(2026, 11, 15));
        assertThat(invertido.desde()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(invertido.hasta()).isEqualTo(LocalDate.of(2026, 11, 10));
        assertThat(invertido.estado()).isEqualTo("PAGADO");
        assertThat(invertido.medioPago()).isNull();
        assertThat(invertido.paciente()).isNull();
    }

    private static PagoForm form(String monto, String medio, String estado, String operacion) {
        PagoForm form = new PagoForm();
        form.setMonto(monto == null ? null : new BigDecimal(monto));
        form.setMedioPago(medio);
        form.setEstado(estado);
        form.setNumeroOperacion(operacion);
        return form;
    }

    private static CitaEstadoDTO cita(String estado) {
        return new CitaEstadoDTO(CITA, 5L, 1L, (short) 1, estado, LocalDate.of(2026, 11, 20), LocalTime.of(9, 0),
                LocalTime.of(10, 0), "PRESENCIAL", null);
    }
}
