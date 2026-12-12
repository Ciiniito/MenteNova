package com.mentenova.integracion;

import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.cita.RegistrarCitaDTO;
import com.mentenova.dto.cita.ReprogramarCitaDTO;
import com.mentenova.dto.pago.PagoForm;
import com.mentenova.entity.Modalidad;
import com.mentenova.service.CitaService;
import com.mentenova.service.MantenimientoCitasService;
import com.mentenova.service.PagoService;
import com.mentenova.service.RecordatorioService;
import com.mentenova.service.ValidacionCitaException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("it")
@Transactional
@WithMockUser(username = FlujoCitasIT.CORREO_ADMIN, roles = "ADMINISTRADOR")
class FlujoCitasIT {

    static final String CORREO_ADMIN = "admin@demo.mentenova.local";

    @Autowired
    private CitaService citaService;

    @Autowired
    private PagoService pagoService;

    @Autowired
    private RecordatorioService recordatorioService;

    @Autowired
    private MantenimientoCitasService mantenimientoService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Clock reloj;

    private UsuarioSesionDTO admin;
    private Long psicologo;
    private Long pacienteA;
    private Long pacienteB;
    private LocalDate lunes;

    @BeforeEach
    void preparar() {
        Long idAdmin = jdbc.queryForObject("SELECT id_usuario FROM usuario WHERE correo = ?", Long.class, CORREO_ADMIN);
        admin = new UsuarioSesionDTO(idAdmin, "Admin", "Administrador Demo", "AD", "ADMINISTRADOR", "Administrador");
        lunes = LocalDate.now(reloj).plusDays(45).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        psicologo = jdbc.queryForObject("""
                SELECT p.id_psicologo
                  FROM psicologo p
                  JOIN usuario u ON u.id_usuario = p.id_usuario
                  JOIN disponibilidad d ON d.id_psicologo = p.id_psicologo
                 WHERE p.activo AND u.activo AND d.activo AND d.dia_semana = 1 AND d.modalidad = 'PRESENCIAL'
                   AND d.hora_inicio <= TIME '09:00' AND d.hora_fin >= TIME '14:00'
                 ORDER BY p.id_psicologo
                 LIMIT 1
                """, Long.class);
        List<Long> pacientes = jdbc.queryForList(
                "SELECT id_paciente FROM paciente WHERE activo ORDER BY id_paciente LIMIT 2", Long.class);
        pacienteA = pacientes.get(0);
        pacienteB = pacientes.get(1);
    }

    @Test
    void rn01_elServicioRechazaUnaCitaQueSeSolapaConOtraActiva() {
        citaService.registrar(admin, cita(pacienteA, lunes, "09:00", "10:00"));

        assertThatThrownBy(() -> citaService.registrar(admin, cita(pacienteB, lunes, "09:30", "10:30")))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e ->
                        assertThat(e.getErrores()).containsKey("horaInicio"));
        assertThat(citasDelDia(lunes)).isEqualTo(1);
    }

    @Test
    void rn01_dosCitasConsecutivasNoSeConsideranSolapadas() {
        citaService.registrar(admin, cita(pacienteA, lunes, "09:00", "10:00"));
        citaService.registrar(admin, cita(pacienteB, lunes, "10:00", "11:00"));

        assertThat(citasDelDia(lunes)).isEqualTo(2);
    }

    @Test
    void rn01_elTriggerDeLaBaseEsLaUltimaBarreraAnteUnInsertDirecto() {
        citaService.registrar(admin, cita(pacienteA, lunes, "09:00", "10:00"));

        assertThatThrownBy(() -> insertarCita(pacienteB, psicologo, "PENDIENTE", lunes, "09:30", "10:30"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("solapa");
    }

    @Test
    void rn01_unaCitaCanceladaLiberaElHorario() {
        Long primera = citaService.registrar(admin, cita(pacienteA, lunes, "09:00", "10:00"));
        citaService.cancelar(admin, primera, "Paciente viaja fuera de Lima");

        Long segunda = citaService.registrar(admin, cita(pacienteB, lunes, "09:00", "10:00"));

        assertThat(estado(primera)).isEqualTo("CANCELADA");
        assertThat(estado(segunda)).isEqualTo("PENDIENTE");
    }

    @Test
    void rn02_rechazaUnaCitaFueraDelHorarioDelPsicologo() {
        LocalDate domingo = lunes.minusDays(1);

        assertThatThrownBy(() -> citaService.registrar(admin, cita(pacienteA, domingo, "09:00", "10:00")))
                .isInstanceOf(ValidacionCitaException.class);
        assertThatThrownBy(() -> citaService.registrar(admin, cita(pacienteA, lunes, "06:00", "07:00")))
                .isInstanceOf(ValidacionCitaException.class);
    }

    @Test
    void rn03_unBloqueoImpideReservarYUnaHabilitacionLoPermite() {
        jdbc.update("""
                INSERT INTO excepcion_disponibilidad (id_psicologo, fecha, hora_inicio, hora_fin, tipo, motivo)
                VALUES (?, ?, TIME '11:00', TIME '12:00', 'BLOQUEO', 'Capacitación interna'),
                       (?, ?, TIME '06:00', TIME '07:00', 'HABILITACION', 'Turno extraordinario')
                """, psicologo, lunes, psicologo, lunes);

        assertThatThrownBy(() -> citaService.registrar(admin, cita(pacienteA, lunes, "11:00", "12:00")))
                .isInstanceOf(ValidacionCitaException.class);
        Long habilitada = citaService.registrar(admin, cita(pacienteA, lunes, "06:00", "07:00"));

        assertThat(estado(habilitada)).isEqualTo("PENDIENTE");
    }

    @Test
    void flujoCompleto_registrarConfirmarPagarReprogramarYCancelar() {
        Long original = citaService.registrar(admin, cita(pacienteA, lunes, "09:00", "10:00"));
        citaService.confirmar(admin, original);
        Long pago = pagoService.registrar(admin, original, pago("150.00", "EFECTIVO"));

        ReprogramarCitaDTO cambio = new ReprogramarCitaDTO();
        cambio.setFecha(lunes.plusDays(1));
        cambio.setHoraInicio(LocalTime.of(10, 0));
        cambio.setHoraFin(LocalTime.of(11, 0));
        cambio.setModalidad(Modalidad.PRESENCIAL);
        cambio.setMotivo("Paciente solicita cambio de fecha");
        Long nueva = citaService.reprogramar(admin, original, cambio);

        assertThat(estado(original)).isEqualTo("REPROGRAMADA");
        assertThat(estado(nueva)).isEqualTo("CONFIRMADA");
        assertThat(eventos(original)).containsExactly("CREADA", "CONFIRMADA", "REPROGRAMADA");
        assertThat(eventos(nueva)).containsExactly("CREADA");
        assertThat(jdbc.queryForObject("""
                SELECT fecha_anterior || ' -> ' || fecha_nueva FROM historial_cita
                 WHERE id_cita = ? AND tipo_evento = 'REPROGRAMADA'
                """, String.class, original)).isEqualTo(lunes + " -> " + lunes.plusDays(1));
        assertThat(jdbc.queryForObject("SELECT id_cita FROM pago WHERE id_pago = ?", Long.class, pago))
                .isEqualTo(nueva);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM auditoria
                 WHERE entidad = 'cita' AND id_entidad IN (?, ?) AND id_usuario = ?
                """, Integer.class, original, nueva, admin.idUsuario())).isGreaterThanOrEqualTo(4);

        citaService.cancelar(admin, nueva, "El paciente ya no puede asistir");

        assertThat(estado(nueva)).isEqualTo("CANCELADA");
        assertThat(jdbc.queryForObject("SELECT motivo FROM historial_cita WHERE id_cita = ? AND tipo_evento = 'CANCELADA'",
                String.class, nueva)).isEqualTo("El paciente ya no puede asistir");
        assertThat(jdbc.queryForObject("SELECT estado FROM pago WHERE id_pago = ?", String.class, pago))
                .isEqualTo("PAGADO");
    }

    @Test
    void rn06_unaCitaAtendidaNoSeCancelaNiVuelveAPendiente() {
        Long id = insertarCita(pacienteA, psicologo, "ATENDIDA", lunes, "09:00", "10:00");

        assertThatThrownBy(() -> citaService.cancelar(admin, id, "Intento de reversión"))
                .isInstanceOfSatisfying(ValidacionCitaException.class, e -> assertThat(e.getErrores())
                        .containsEntry("general", "No se puede cancelar una cita atendida."));
        assertThatThrownBy(() -> jdbc.update("""
                UPDATE cita SET id_estado_cita = (SELECT id_estado_cita FROM estado_cita WHERE codigo = 'PENDIENTE')
                 WHERE id_cita = ?
                """, id))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("estado final");
    }

    @Test
    void rn06_elAdministradorPuedeCorregirLaAsistenciaConMotivo() {
        Long id = insertarCita(pacienteA, psicologo, "ATENDIDA", lunes, "09:00", "10:00");

        citaService.corregirAtencion(admin, id, false, "El paciente no llegó, error de registro");

        assertThat(estado(id)).isEqualTo("NO_ASISTIO");
        assertThat(jdbc.queryForObject("SELECT motivo FROM historial_cita WHERE id_cita = ? AND tipo_evento = 'CAMBIO_ESTADO'",
                String.class, id)).startsWith("Corrección autorizada:");
    }

    @Test
    void pagos_laBaseTambienRechazaMontosNegativos() {
        Long id = citaService.registrar(admin, cita(pacienteA, lunes, "09:00", "10:00"));

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO pago (id_cita, monto, medio_pago, estado, registrado_por)
                VALUES (?, -1.00, 'EFECTIVO', 'PAGADO', ?)
                """, id, admin.idUsuario()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_pago_monto");
    }

    @Test
    void pagos_unaCitaNoAdmiteDosPagosActivos() {
        Long id = citaService.registrar(admin, cita(pacienteA, lunes, "09:00", "10:00"));
        pagoService.registrar(admin, id, pago("150.00", "EFECTIVO"));

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO pago (id_cita, monto, medio_pago, estado, registrado_por)
                VALUES (?, 150.00, 'EFECTIVO', 'PENDIENTE', ?)
                """, id, admin.idUsuario()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("uq_pago_activo_por_cita");
    }

    @Test
    void recordatorios_seGeneranUnaSolaVezParaCitasConfirmadasDeLasProximas24Horas() {
        LocalDateTime inicio = LocalDateTime.now(reloj).plusMinutes(90).truncatedTo(ChronoUnit.MINUTES);
        Assumptions.assumeTrue(inicio.toLocalTime().isBefore(LocalTime.of(23, 30)),
                "La cita de prueba cruzaría la medianoche");
        Long libre = psicologoLibre(inicio.toLocalDate(), inicio.toLocalTime(), inicio.toLocalTime().plusMinutes(20));
        Long id = insertarCita(pacienteSinCitas(inicio.toLocalDate()), libre, "CONFIRMADA", inicio.toLocalDate(),
                inicio.toLocalTime().toString(), inicio.toLocalTime().plusMinutes(20).toString());

        RecordatorioService.Resultado primera = recordatorioService.procesar();
        RecordatorioService.Resultado segunda = recordatorioService.procesar();

        assertThat(primera.generados()).isGreaterThanOrEqualTo(1);
        assertThat(primera.errores()).isZero();
        assertThat(segunda.generados()).isZero();
        assertThat(jdbc.queryForList("""
                SELECT tipo || '/' || estado || '/' || (fecha_envio IS NOT NULL) FROM notificacion WHERE id_cita = ?
                """, String.class, id)).containsExactly("RECORDATORIO/ENVIADA/true");
        assertThat(jdbc.queryForObject("SELECT mensaje FROM notificacion WHERE id_cita = ?", String.class, id))
                .containsIgnoringCase("cita").doesNotContainIgnoringCase("diagn");
    }

    @Test
    void mantenimiento_cancelaLasCitasPendientesQueVencieronSinConfirmarse() {
        LocalDate ayer = LocalDate.now(reloj).minusDays(1);
        Long id = insertarCita(pacienteSinCitas(ayer), psicologo, "PENDIENTE", ayer, "06:00", "06:30");

        MantenimientoCitasService.Resultado resultado = mantenimientoService.cerrarCitasVencidas();

        assertThat(resultado.canceladas()).isGreaterThanOrEqualTo(1);
        assertThat(estado(id)).isEqualTo("CANCELADA");
        assertThat(jdbc.queryForObject("""
                SELECT u.correo FROM historial_cita h JOIN usuario u ON u.id_usuario = h.id_usuario
                 WHERE h.id_cita = ? AND h.tipo_evento = 'CANCELADA'
                """, String.class, id)).isEqualTo("sistema@mentenova.local");
    }

    private RegistrarCitaDTO cita(Long paciente, LocalDate fecha, String inicio, String fin) {
        RegistrarCitaDTO form = new RegistrarCitaDTO();
        form.setIdPaciente(paciente);
        form.setIdPsicologo(psicologo);
        form.setFecha(fecha);
        form.setHoraInicio(LocalTime.parse(inicio));
        form.setHoraFin(LocalTime.parse(fin));
        form.setModalidad(Modalidad.PRESENCIAL);
        form.setMotivoAdministrativo("Prueba de integración");
        return form;
    }

    private static PagoForm pago(String monto, String medio) {
        PagoForm form = new PagoForm();
        form.setMonto(new BigDecimal(monto));
        form.setMedioPago(medio);
        form.setEstado("PAGADO");
        return form;
    }

    private Long insertarCita(Long paciente, Long idPsicologo, String estado, LocalDate fecha, String inicio,
                              String fin) {
        return jdbc.queryForObject("""
                INSERT INTO cita (id_paciente, id_psicologo, id_estado_cita, fecha, hora_inicio, hora_fin, modalidad,
                                  creado_por)
                VALUES (?, ?, (SELECT id_estado_cita FROM estado_cita WHERE codigo = ?), ?, ?::time, ?::time,
                        'PRESENCIAL', ?)
                RETURNING id_cita
                """, Long.class, paciente, idPsicologo, estado, fecha, inicio, fin, admin.idUsuario());
    }

    private Long psicologoLibre(LocalDate fecha, LocalTime inicio, LocalTime fin) {
        List<Long> libres = jdbc.queryForList("""
                SELECT p.id_psicologo FROM psicologo p
                 WHERE NOT EXISTS (
                       SELECT 1 FROM cita c JOIN estado_cita e ON e.id_estado_cita = c.id_estado_cita
                        WHERE c.id_psicologo = p.id_psicologo AND c.fecha = ?
                          AND e.codigo IN ('PENDIENTE', 'CONFIRMADA') AND c.hora_inicio < ? AND c.hora_fin > ?)
                 ORDER BY p.id_psicologo
                """, Long.class, fecha, fin, inicio);
        Assumptions.assumeFalse(libres.isEmpty(), "Ningún psicólogo libre para la cita de prueba");
        return libres.get(0);
    }

    private Long pacienteSinCitas(LocalDate fecha) {
        return jdbc.queryForObject("""
                SELECT pa.id_paciente FROM paciente pa
                 WHERE pa.activo AND NOT EXISTS (SELECT 1 FROM cita c WHERE c.id_paciente = pa.id_paciente AND c.fecha = ?)
                 ORDER BY pa.id_paciente LIMIT 1
                """, Long.class, fecha);
    }

    private String estado(Long idCita) {
        return jdbc.queryForObject("""
                SELECT e.codigo FROM cita c JOIN estado_cita e ON e.id_estado_cita = c.id_estado_cita
                 WHERE c.id_cita = ?
                """, String.class, idCita);
    }

    private List<String> eventos(Long idCita) {
        return jdbc.queryForList("SELECT tipo_evento FROM historial_cita WHERE id_cita = ? ORDER BY id_historial",
                String.class, idCita);
    }

    private Integer citasDelDia(LocalDate fecha) {
        return jdbc.queryForObject("SELECT count(*) FROM cita WHERE id_psicologo = ? AND fecha = ?", Integer.class,
                psicologo, fecha);
    }
}
