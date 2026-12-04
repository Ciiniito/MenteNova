package com.mentenova.service;

import com.mentenova.dto.PaginaDTO;
import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.cita.AccionesCitaDTO;
import com.mentenova.dto.cita.CitaDTO;
import com.mentenova.dto.cita.CitaDetalleDTO;
import com.mentenova.dto.cita.CitaEstadoDTO;
import com.mentenova.dto.cita.CitaVistaDTO;
import com.mentenova.dto.cita.EventoHistorialDTO;
import com.mentenova.dto.cita.FiltroCitaDTO;
import com.mentenova.dto.cita.RegistrarCitaDTO;
import com.mentenova.dto.cita.ReprogramarCitaDTO;
import com.mentenova.dto.pago.PagoDTO;
import com.mentenova.dto.reporte.OpcionDTO;
import com.mentenova.entity.Cita;
import com.mentenova.entity.Modalidad;
import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.repository.CitaConsultaRepository;
import com.mentenova.repository.CitaRepository;
import com.mentenova.repository.PagoRepository;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@Transactional(readOnly = true)
@PreAuthorize("hasAnyRole('ADMINISTRADOR', 'RECEPCIONISTA')")
public class CitaService {

    private static final Logger log = LoggerFactory.getLogger(CitaService.class);

    public static final int TAMANO_PAGINA = 15;
    static final String ESTADO_INICIAL = "PENDIENTE";
    static final String PENDIENTE = "PENDIENTE";
    static final String CONFIRMADA = "CONFIRMADA";
    static final String ATENDIDA = "ATENDIDA";
    static final String NO_ASISTIO = "NO_ASISTIO";
    static final String CANCELADA = "CANCELADA";
    static final String REPROGRAMADA = "REPROGRAMADA";
    private static final int MAXIMO_MOTIVO = 250;
    private static final int MINIMO_MOTIVO_CAMBIO = 5;
    private static final int MAXIMO_OBSERVACION = 500;

    private final CitaRepository citaRepository;
    private final CitaConsultaRepository consultas;
    private final DisponibilidadService disponibilidad;
    private final PagoRepository pagos;
    private final AccesoPsicologoService acceso;
    private final MetricasNegocio metricas;
    private final Clock reloj;

    public CitaService(CitaRepository citaRepository, CitaConsultaRepository consultas,
                       DisponibilidadService disponibilidad, PagoRepository pagos, AccesoPsicologoService acceso,
                       MetricasNegocio metricas, Clock reloj) {
        this.citaRepository = citaRepository;
        this.consultas = consultas;
        this.disponibilidad = disponibilidad;
        this.pagos = pagos;
        this.acceso = acceso;
        this.metricas = metricas;
        this.reloj = reloj;
    }

    public PaginaDTO<CitaDTO> buscar(LocalDate fecha, String estado, String paciente, int pagina) {
        String texto = PacienteService.normalizarTexto(paciente);
        FiltroCitaDTO filtro = new FiltroCitaDTO(fecha, LocalDate.now(reloj), normalizarEstado(estado),
                texto.isEmpty() ? null : texto);
        long total = consultas.contar(filtro);
        int totalPaginas = (int) Math.max(1, (total + TAMANO_PAGINA - 1) / TAMANO_PAGINA);
        int paginaActual = Math.min(Math.max(1, pagina), totalPaginas);
        return PaginaDTO.de(consultas.listar(filtro, TAMANO_PAGINA, (paginaActual - 1) * TAMANO_PAGINA),
                paginaActual, TAMANO_PAGINA, total);
    }

    /** Devuelve el código si corresponde a un estado de cita; de lo contrario, {@code null} (sin filtro). */
    public String normalizarEstado(String estado) {
        if (estado == null || estado.isBlank()) {
            return null;
        }
        String codigo = estado.strip();
        return estados().stream().anyMatch(e -> e.valor().equals(codigo)) ? codigo : null;
    }

    public List<OpcionDTO> estados() {
        return consultas.estados();
    }

    public List<OpcionDTO> pacientes() {
        return consultas.pacientesActivos();
    }

    public List<OpcionDTO> psicologos() {
        return consultas.psicologosActivos();
    }

    @Transactional
    public Long registrar(UsuarioSesionDTO usuario, RegistrarCitaDTO form) {
        Timer.Sample muestra = metricas.iniciar();
        boolean exito = false;
        try {
            validar(form);
            validarReserva(form.getIdPaciente(), form.getIdPsicologo(), form.getFecha(), form.getHoraInicio(),
                    form.getHoraFin(), form.getModalidad());
            Short idEstado = idEstado(ESTADO_INICIAL);
            Long id = guardarCita(usuario, form.getIdPaciente(), form.getIdPsicologo(), idEstado, form.getFecha(),
                    form.getHoraInicio(), form.getHoraFin(), form.getModalidad(),
                    limpiar(form.getMotivoAdministrativo()), limpiar(form.getObservacion()));
            consultas.registrarHistorialCreacion(id, usuario.idUsuario(), idEstado, form.getFecha(), form.getHoraInicio());
            log.info("Cita registrada id={} psicologo={} fecha={} {}-{} usuario={}", id, form.getIdPsicologo(),
                    form.getFecha(), form.getHoraInicio(), form.getHoraFin(), usuario.idUsuario());
            exito = true;
            return id;
        } finally {
            metricas.agendamiento(muestra, "registrar", exito);
        }
    }

    private void validarReserva(Long idPaciente, Long idPsicologo, LocalDate fecha, LocalTime inicio, LocalTime fin,
                                Modalidad modalidad) {
        // Bloquea al psicólogo y revalida su disponibilidad en esta misma transacción (Docs/API_DISPONIBILIDAD.md).
        try {
            disponibilidad.validarParaReserva(idPsicologo, fecha, inicio, fin, modalidad);
        } catch (IllegalArgumentException e) {
            throw new ValidacionCitaException(Map.of("horaInicio",
                    "El psicólogo no está disponible en ese horario. Elige uno de los horarios libres."));
        }
        if (consultas.pacienteTieneCruce(idPaciente, fecha, inicio, fin)) {
            throw new ValidacionCitaException(Map.of("horaInicio",
                    "El paciente ya tiene otra cita pendiente o confirmada que se cruza con ese horario."));
        }
    }

    private Long guardarCita(UsuarioSesionDTO usuario, Long idPaciente, Long idPsicologo, Short idEstado,
                             LocalDate fecha, LocalTime inicio, LocalTime fin, Modalidad modalidad,
                             String motivo, String observacion) {
        Cita cita = new Cita();
        cita.setIdPaciente(idPaciente);
        cita.setIdPsicologo(idPsicologo);
        cita.setIdEstadoCita(idEstado);
        cita.setFecha(fecha);
        cita.setHoraInicio(inicio);
        cita.setHoraFin(fin);
        cita.setModalidad(modalidad.name());
        cita.setMotivoAdministrativo(motivo);
        cita.setObservacion(observacion);
        cita.setCreadoPor(usuario.idUsuario());

        consultas.registrarUsuarioAuditoria(usuario.idUsuario());
        try {
            return citaRepository.saveAndFlush(cita).getId();
        } catch (DataAccessException e) {
            String detalle = String.valueOf(e.getMostSpecificCause().getMessage());
            if (detalle.contains("solapa")) {
                throw new ValidacionCitaException(Map.of("horaInicio",
                        "El psicólogo ya tiene una cita activa que se cruza con ese horario."));
            }
            log.warn("No se pudo guardar la cita del psicologo {} el {}: {}", idPsicologo, fecha, e.getClass().getSimpleName());
            throw new ValidacionCitaException(Map.of(ValidacionCitaException.GENERAL,
                    "No se pudo registrar la cita. Revisa los datos e intenta nuevamente."));
        }
    }

    private void validar(RegistrarCitaDTO form) {
        Map<String, String> errores = new LinkedHashMap<>();
        if (form.getIdPaciente() == null) {
            errores.put("idPaciente", "Selecciona el paciente.");
        } else {
            Optional<Boolean> activo = consultas.pacienteActivo(form.getIdPaciente());
            if (activo.isEmpty()) {
                errores.put("idPaciente", "El paciente seleccionado no existe.");
            } else if (!activo.get()) {
                errores.put("idPaciente", "El paciente está inactivo. Actívalo antes de agendarle una cita.");
            }
        }
        if (form.getIdPsicologo() == null) {
            errores.put("idPsicologo", "Selecciona el psicólogo.");
        } else {
            Optional<Boolean> activo = consultas.psicologoActivo(form.getIdPsicologo());
            if (activo.isEmpty()) {
                errores.put("idPsicologo", "El psicólogo seleccionado no existe.");
            } else if (!activo.get()) {
                errores.put("idPsicologo", "El psicólogo está inactivo y no puede recibir citas.");
            }
        }
        if (form.getModalidad() == null) {
            errores.put("modalidad", "Selecciona la modalidad.");
        }
        validarHorario(form.getFecha(), form.getHoraInicio(), form.getHoraFin(), errores);
        validarTexto("motivoAdministrativo", form.getMotivoAdministrativo(), MAXIMO_MOTIVO,
                "El motivo no puede exceder 250 caracteres.", errores);
        validarTexto("observacion", form.getObservacion(), MAXIMO_OBSERVACION,
                "La observación no puede exceder 500 caracteres.", errores);
        if (!errores.isEmpty()) {
            throw new ValidacionCitaException(errores);
        }
    }

    private void validarHorario(LocalDate fecha, LocalTime inicio, LocalTime fin, Map<String, String> errores) {
        LocalDate hoy = LocalDate.now(reloj);
        if (fecha == null) {
            errores.put("fecha", "Indica la fecha de la cita.");
        } else if (fecha.isBefore(hoy)) {
            errores.put("fecha", "La fecha no puede ser anterior a hoy.");
        }
        if (inicio == null) {
            errores.put("horaInicio", "Indica la hora de inicio.");
        }
        if (fin == null) {
            errores.put("horaFin", "Indica la hora de fin.");
        }
        if (inicio != null && fin != null && !fin.isAfter(inicio)) {
            errores.put("horaFin", "La hora de fin debe ser posterior a la de inicio.");
        } else if (inicio != null && hoy.equals(fecha) && !inicio.isAfter(LocalTime.now(reloj))) {
            errores.put("horaInicio", "Para hoy, la hora de inicio debe ser posterior a la hora actual.");
        }
    }

    private static void validarTexto(String campo, String texto, int maximo, String mensajeLongitud,
                                     Map<String, String> errores) {
        String limpio = limpiar(texto);
        if (limpio == null) {
            return;
        }
        if (limpio.length() > maximo) {
            errores.put(campo, mensajeLongitud);
        } else if (ValidadorDatosClinicos.contieneDatosClinicos(limpio)) {
            errores.put(campo, ValidadorDatosClinicos.MENSAJE);
        }
    }

    public CitaVistaDTO detalle(UsuarioSesionDTO usuario, Long id) {
        CitaDetalleDTO cita = consultas.detalle(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "La cita no existe."));
        List<PagoDTO> pagosCita = pagos.porCita(id);
        return new CitaVistaDTO(cita, consultas.historial(id), consultas.atencion(id).orElse(null), pagosCita,
                acciones(usuario, cita, pagosCita));
    }

    AccionesCitaDTO acciones(UsuarioSesionDTO usuario, CitaDetalleDTO cita, List<PagoDTO> pagosCita) {
        LocalDateTime ahora = ahora();
        String estado = cita.estadoCodigo();
        boolean modificable = admiteCambioDeHorario(estado, cita.inicio(), ahora);
        boolean cerrada = CANCELADA.equals(estado) || REPROGRAMADA.equals(estado);
        return new AccionesCitaDTO(
                PENDIENTE.equals(estado) && cita.fin().isAfter(ahora),
                modificable,
                modificable,
                CONFIRMADA.equals(estado) && !cita.inicio().isAfter(ahora),
                usuario.esAdministrador() && (ATENDIDA.equals(estado) || NO_ASISTIO.equals(estado)),
                !cerrada && pagosCita.stream().noneMatch(PagoDTO::activo),
                usuario.esAdministrador());
    }

    private static boolean admiteCambioDeHorario(String estado, LocalDateTime inicio, LocalDateTime ahora) {
        return PENDIENTE.equals(estado) || (CONFIRMADA.equals(estado) && inicio.isAfter(ahora));
    }

    @Transactional
    public void confirmar(UsuarioSesionDTO usuario, Long id) {
        CitaEstadoDTO cita = bloquear(id);
        if (!PENDIENTE.equals(cita.estado())) {
            throw rechazo("Solo se confirman citas pendientes. Esta cita está " + etiqueta(cita.estado()) + ".");
        }
        if (!cita.fin().isAfter(ahora())) {
            throw rechazo("El horario de la cita ya pasó: cancélala o reprográmala.");
        }
        cambiarEstado(usuario, cita, CONFIRMADA, "CONFIRMADA", null);
        metricas.operacionCita("confirmar", "exito");
        log.info("Cita confirmada id={} usuario={}", id, usuario.idUsuario());
    }

    @Transactional
    public void cancelar(UsuarioSesionDTO usuario, Long id, String motivo) {
        String motivoLimpio = motivoObligatorio(motivo, "cancelar");
        CitaEstadoDTO cita = bloquear(id);
        if (!admiteCambioDeHorario(cita.estado(), cita.inicio(), ahora())) {
            throw rechazo(CONFIRMADA.equals(cita.estado())
                    ? "La cita ya empezó: registra si el paciente asistió en lugar de cancelarla."
                    : "No se puede cancelar una cita " + etiqueta(cita.estado()) + ".");
        }
        cambiarEstado(usuario, cita, CANCELADA, "CANCELADA", motivoLimpio);
        int anulados = pagos.anularPendientes(id);
        metricas.operacionCita("cancelar", "exito");
        log.info("Cita cancelada id={} pagosPendientesAnulados={} usuario={}", id, anulados, usuario.idUsuario());
    }

    @Transactional
    public Long reprogramar(UsuarioSesionDTO usuario, Long id, ReprogramarCitaDTO form) {
        Timer.Sample muestra = metricas.iniciar();
        boolean exito = false;
        try {
            Map<String, String> errores = new LinkedHashMap<>();
            String motivo = limpiar(form.getMotivo());
            if (motivo == null || motivo.length() < MINIMO_MOTIVO_CAMBIO) {
                errores.put("motivo", "Indica el motivo de la reprogramación (mínimo 5 caracteres).");
            } else {
                validarTexto("motivo", motivo, MAXIMO_MOTIVO, "El motivo no puede exceder 250 caracteres.", errores);
            }
            if (form.getModalidad() == null) {
                errores.put("modalidad", "Selecciona la modalidad.");
            }
            validarHorario(form.getFecha(), form.getHoraInicio(), form.getHoraFin(), errores);
            if (!errores.isEmpty()) {
                throw new ValidacionCitaException(errores);
            }

            CitaEstadoDTO original = bloquear(id);
            if (!admiteCambioDeHorario(original.estado(), original.inicio(), ahora())) {
                throw rechazo(CONFIRMADA.equals(original.estado())
                        ? "La cita ya empezó: registra si el paciente asistió en lugar de reprogramarla."
                        : "No se puede reprogramar una cita " + etiqueta(original.estado()) + ".");
            }
            if (original.fecha().equals(form.getFecha()) && original.horaInicio().equals(form.getHoraInicio())
                    && original.horaFin().equals(form.getHoraFin())
                    && original.modalidad().equals(form.getModalidad().name())) {
                throw new ValidacionCitaException(Map.of("horaInicio", "Elige un horario distinto al actual."));
            }

            Short idReprogramada = idEstado(REPROGRAMADA);
            consultas.registrarUsuarioAuditoria(usuario.idUsuario());
            consultas.actualizarEstado(id, idReprogramada);

            validarReserva(original.idPaciente(), original.idPsicologo(), form.getFecha(), form.getHoraInicio(),
                    form.getHoraFin(), form.getModalidad());
            Long nueva = guardarCita(usuario, original.idPaciente(), original.idPsicologo(), original.idEstado(),
                    form.getFecha(), form.getHoraInicio(), form.getHoraFin(), form.getModalidad(),
                    original.motivoAdministrativo(), "Reprogramada desde la cita #" + id + ".");

            consultas.registrarHistorial(new EventoHistorialDTO(id, usuario.idUsuario(), "REPROGRAMADA",
                    original.idEstado(), idReprogramada, original.fecha(), original.horaInicio(),
                    form.getFecha(), form.getHoraInicio(), recortar(motivo + " (nueva cita #" + nueva + ")")));
            consultas.registrarHistorial(new EventoHistorialDTO(nueva, usuario.idUsuario(), "CREADA",
                    null, original.idEstado(), original.fecha(), original.horaInicio(),
                    form.getFecha(), form.getHoraInicio(), "Reprogramación de la cita #" + id));
            int trasladados = pagos.transferirActivos(id, nueva);
            log.info("Cita reprogramada id={} nuevaCita={} {} {}-{} pagosTrasladados={} usuario={}", id, nueva,
                    form.getFecha(), form.getHoraInicio(), form.getHoraFin(), trasladados, usuario.idUsuario());
            exito = true;
            return nueva;
        } finally {
            metricas.agendamiento(muestra, "reprogramar", exito);
        }
    }

    @Transactional
    @PreAuthorize("hasAnyRole('ADMINISTRADOR', 'RECEPCIONISTA', 'PSICOLOGO')")
    public void registrarAtencion(UsuarioSesionDTO usuario, Long id, boolean asistio, String observacion) {
        String observacionLimpia = limpiar(observacion);
        Map<String, String> errores = new LinkedHashMap<>();
        validarTexto("observacion", observacionLimpia, MAXIMO_OBSERVACION,
                "La observación no puede exceder 500 caracteres.", errores);
        if (!errores.isEmpty()) {
            throw new ValidacionCitaException(errores);
        }

        CitaEstadoDTO cita = bloquear(id);
        if (UsuarioSesionDTO.PSICOLOGO.equals(usuario.rol()) && !acceso.propio().equals(cita.idPsicologo())) {
            throw new AccessDeniedException("Solo puedes registrar la atención de tus propias citas.");
        }
        if (!CONFIRMADA.equals(cita.estado())) {
            throw rechazo("Solo se registra la atención de citas confirmadas. Esta cita está "
                    + etiqueta(cita.estado()) + ".");
        }
        if (cita.inicio().isAfter(ahora())) {
            throw rechazo("La atención se registra a partir de la hora de inicio de la cita.");
        }
        String destino = asistio ? ATENDIDA : NO_ASISTIO;
        cambiarEstado(usuario, cita, destino, destino, null);
        consultas.guardarAtencion(id, asistio, observacionLimpia);
        metricas.operacionCita(asistio ? "atendida" : "no_asistio", "exito");
        log.info("Atencion registrada cita={} estado={} usuario={}", id, destino, usuario.idUsuario());
    }

    @Transactional
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public void corregirAtencion(UsuarioSesionDTO usuario, Long id, boolean asistio, String motivo) {
        String motivoLimpio = motivoObligatorio(motivo, "corregir");
        CitaEstadoDTO cita = bloquear(id);
        if (!ATENDIDA.equals(cita.estado()) && !NO_ASISTIO.equals(cita.estado())) {
            throw rechazo("Solo se corrige la asistencia de citas registradas como atendidas o como inasistencia.");
        }
        String destino = asistio ? ATENDIDA : NO_ASISTIO;
        if (destino.equals(cita.estado())) {
            throw rechazo("La cita ya está registrada como " + etiqueta(destino) + ".");
        }
        cambiarEstado(usuario, cita, destino, "CAMBIO_ESTADO", recortar("Corrección autorizada: " + motivoLimpio));
        consultas.corregirAtencion(id, asistio);
        metricas.operacionCita("corregir_atencion", "exito");
        log.warn("Asistencia corregida por administrador cita={} {}->{} usuario={}", id, cita.estado(), destino,
                usuario.idUsuario());
    }

    private CitaEstadoDTO bloquear(Long id) {
        return consultas.bloquear(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "La cita no existe."));
    }

    private void cambiarEstado(UsuarioSesionDTO usuario, CitaEstadoDTO cita, String destino, String tipoEvento,
                               String motivo) {
        Short idDestino = idEstado(destino);
        consultas.registrarUsuarioAuditoria(usuario.idUsuario());
        try {
            consultas.actualizarEstado(cita.id(), idDestino);
        } catch (DataAccessException e) {
            log.warn("La base rechazo el cambio de la cita {} a {}: {}", cita.id(), destino,
                    e.getMostSpecificCause().getMessage());
            throw rechazo("No se pudo cambiar el estado de la cita. Actualiza la página e intenta nuevamente.");
        }
        consultas.registrarHistorial(EventoHistorialDTO.cambioEstado(cita.id(), usuario.idUsuario(), tipoEvento,
                cita.idEstado(), idDestino, motivo));
    }

    private Short idEstado(String codigo) {
        return consultas.idEstado(codigo)
                .orElseThrow(() -> new IllegalStateException("Falta el estado " + codigo + " en estado_cita."));
    }

    private static String motivoObligatorio(String motivo, String accion) {
        String limpio = limpiar(motivo);
        if (limpio == null || limpio.length() < MINIMO_MOTIVO_CAMBIO) {
            throw new ValidacionCitaException(Map.of("motivo",
                    "Indica el motivo para " + accion + " la cita (mínimo 5 caracteres)."));
        }
        if (limpio.length() > MAXIMO_MOTIVO) {
            throw new ValidacionCitaException(Map.of("motivo", "El motivo no puede exceder 250 caracteres."));
        }
        if (ValidadorDatosClinicos.contieneDatosClinicos(limpio)) {
            throw new ValidacionCitaException(Map.of("motivo", ValidadorDatosClinicos.MENSAJE));
        }
        return limpio;
    }

    private LocalDateTime ahora() {
        return LocalDateTime.now(reloj);
    }

    private static ValidacionCitaException rechazo(String mensaje) {
        return new ValidacionCitaException(Map.of(ValidacionCitaException.GENERAL, mensaje));
    }

    private static String etiqueta(String estado) {
        return switch (estado) {
            case PENDIENTE -> "pendiente";
            case CONFIRMADA -> "confirmada";
            case ATENDIDA -> "atendida";
            case NO_ASISTIO -> "como inasistencia";
            case CANCELADA -> "cancelada";
            case REPROGRAMADA -> "reprogramada";
            default -> estado.toLowerCase();
        };
    }

    private static String recortar(String texto) {
        return texto.length() <= MAXIMO_MOTIVO ? texto : texto.substring(0, MAXIMO_MOTIVO - 1) + "…";
    }

    private static String limpiar(String texto) {
        if (texto == null) {
            return null;
        }
        String limpio = texto.strip();
        return limpio.isEmpty() ? null : limpio;
    }
}
