package com.mentenova.service;

import com.mentenova.dto.PaginaDTO;
import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.cita.CitaEstadoDTO;
import com.mentenova.dto.pago.FiltroPagoDTO;
import com.mentenova.dto.pago.PagoEstadoDTO;
import com.mentenova.dto.pago.PagoFilaDTO;
import com.mentenova.dto.pago.PagoForm;
import com.mentenova.dto.pago.TotalesPagoDTO;
import com.mentenova.dto.reporte.OpcionDTO;
import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.repository.CitaConsultaRepository;
import com.mentenova.repository.PagoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@Transactional(readOnly = true)
@PreAuthorize("hasAnyRole('ADMINISTRADOR', 'RECEPCIONISTA')")
public class PagoService {

    private static final Logger log = LoggerFactory.getLogger(PagoService.class);

    public static final int TAMANO_PAGINA = 15;
    public static final List<String> MEDIOS = List.of("EFECTIVO", "TARJETA", "TRANSFERENCIA", "YAPE", "PLIN", "OTRO");
    public static final List<String> ESTADOS = List.of("PENDIENTE", "PAGADO", "ANULADO");
    static final Set<String> MEDIOS_CON_OPERACION = Set.of("TARJETA", "TRANSFERENCIA", "YAPE", "PLIN");
    static final BigDecimal MONTO_MAXIMO = new BigDecimal("99999999.99");
    private static final int MAXIMO_OPERACION = 50;

    private final PagoRepository pagos;
    private final CitaConsultaRepository citas;
    private final MetricasNegocio metricas;
    private final Clock reloj;

    public PagoService(PagoRepository pagos, CitaConsultaRepository citas, MetricasNegocio metricas, Clock reloj) {
        this.pagos = pagos;
        this.citas = citas;
        this.metricas = metricas;
        this.reloj = reloj;
    }

    public FiltroPagoDTO filtro(LocalDate desde, LocalDate hasta, String estado, String medio, String paciente) {
        LocalDate hoy = LocalDate.now(reloj);
        LocalDate inicio = desde == null ? hoy.withDayOfMonth(1) : desde;
        LocalDate fin = hasta == null ? hoy : hasta;
        if (fin.isBefore(inicio)) {
            LocalDate auxiliar = inicio;
            inicio = fin;
            fin = auxiliar;
        }
        String texto = PacienteService.normalizarTexto(paciente);
        return new FiltroPagoDTO(inicio, fin, valorPermitido(estado, ESTADOS), valorPermitido(medio, MEDIOS),
                texto.isEmpty() ? null : texto);
    }

    public PaginaDTO<PagoFilaDTO> buscar(FiltroPagoDTO filtro, int pagina) {
        long total = pagos.contar(filtro);
        int totalPaginas = (int) Math.max(1, (total + TAMANO_PAGINA - 1) / TAMANO_PAGINA);
        int paginaActual = Math.min(Math.max(1, pagina), totalPaginas);
        return PaginaDTO.de(pagos.listar(filtro, TAMANO_PAGINA, (paginaActual - 1) * TAMANO_PAGINA),
                paginaActual, TAMANO_PAGINA, total);
    }

    public TotalesPagoDTO totales(FiltroPagoDTO filtro) {
        return pagos.totales(filtro);
    }

    public List<OpcionDTO> medios() {
        return MEDIOS.stream().map(m -> new OpcionDTO(m, etiquetaMedio(m))).toList();
    }

    public List<OpcionDTO> estados() {
        return ESTADOS.stream().map(e -> new OpcionDTO(e, e.charAt(0) + e.substring(1).toLowerCase(Locale.ROOT))).toList();
    }

    @Transactional
    public Long registrar(UsuarioSesionDTO usuario, Long idCita, PagoForm form) {
        Map<String, String> errores = new LinkedHashMap<>();
        BigDecimal monto = form.getMonto();
        if (monto == null) {
            errores.put("monto", "Indica el monto.");
        } else if (monto.signum() < 0) {
            errores.put("monto", "El monto no puede ser negativo.");
        } else if (monto.stripTrailingZeros().scale() > 2) {
            errores.put("monto", "Usa como máximo dos decimales.");
        } else if (monto.compareTo(MONTO_MAXIMO) > 0) {
            errores.put("monto", "El monto excede el máximo permitido.");
        }
        String medio = valorPermitido(form.getMedioPago(), MEDIOS);
        if (medio == null) {
            errores.put("medioPago", "Selecciona un medio de pago válido.");
        }
        String estado = valorPermitido(form.getEstado(), List.of("PAGADO", "PENDIENTE"));
        if (estado == null) {
            errores.put("estado", "El pago se registra como pagado o pendiente.");
        }
        String operacion = limpiar(form.getNumeroOperacion());
        validarOperacion(medio, "PAGADO".equals(estado), operacion, errores);
        if (!errores.isEmpty()) {
            throw new ValidacionPagoException(errores);
        }

        CitaEstadoDTO cita = citas.bloquear(idCita)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "La cita no existe."));
        if (CitaService.CANCELADA.equals(cita.estado()) || CitaService.REPROGRAMADA.equals(cita.estado())) {
            throw rechazo("No se registran pagos de citas canceladas o reprogramadas.");
        }
        if (pagos.tienePagoActivo(idCita)) {
            throw rechazo("La cita ya tiene un pago pendiente o registrado. Anúlalo antes de registrar otro.");
        }

        citas.registrarUsuarioAuditoria(usuario.idUsuario());
        Long id;
        try {
            id = pagos.insertar(idCita, monto.setScale(2), medio, estado, operacion, usuario.idUsuario());
        } catch (DataIntegrityViolationException e) {
            log.warn("La base rechazo el pago de la cita {}: {}", idCita, e.getMostSpecificCause().getMessage());
            throw rechazo("No se pudo registrar el pago. Actualiza la página e intenta nuevamente.");
        }
        metricas.pagoRegistrado(estado, monto);
        log.info("Pago registrado id={} cita={} monto={} medio={} estado={} usuario={}", id, idCita, monto, medio,
                estado, usuario.idUsuario());
        return id;
    }

    @Transactional
    public Long confirmar(UsuarioSesionDTO usuario, Long idPago, String numeroOperacion) {
        PagoEstadoDTO pago = bloquear(idPago);
        if (!"PENDIENTE".equals(pago.estado())) {
            throw rechazo("Solo se cobran pagos pendientes.");
        }
        String operacion = limpiar(numeroOperacion);
        Map<String, String> errores = new LinkedHashMap<>();
        validarOperacion(pago.medioPago(), true, operacion, errores);
        if (!errores.isEmpty()) {
            throw new ValidacionPagoException(errores);
        }
        citas.registrarUsuarioAuditoria(usuario.idUsuario());
        pagos.marcarPagado(idPago, operacion);
        metricas.pagoRegistrado("PAGADO", pago.monto());
        log.info("Pago cobrado id={} cita={} usuario={}", idPago, pago.idCita(), usuario.idUsuario());
        return pago.idCita();
    }

    @Transactional
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public Long anular(UsuarioSesionDTO usuario, Long idPago, String motivo) {
        String motivoLimpio = limpiar(motivo);
        if (motivoLimpio == null || motivoLimpio.length() < 5) {
            throw new ValidacionPagoException(Map.of("motivo", "Indica el motivo de la anulación (mínimo 5 caracteres)."));
        }
        if (motivoLimpio.length() > 250) {
            throw new ValidacionPagoException(Map.of("motivo", "El motivo no puede exceder 250 caracteres."));
        }
        PagoEstadoDTO pago = bloquear(idPago);
        if ("ANULADO".equals(pago.estado())) {
            throw rechazo("El pago ya está anulado.");
        }
        citas.registrarUsuarioAuditoria(usuario.idUsuario());
        pagos.anular(idPago);
        pagos.auditarAnulacion(usuario.idUsuario(), idPago, motivoLimpio);
        log.warn("Pago anulado id={} cita={} estadoAnterior={} usuario={}", idPago, pago.idCita(), pago.estado(),
                usuario.idUsuario());
        return pago.idCita();
    }

    private PagoEstadoDTO bloquear(Long idPago) {
        return pagos.bloquear(idPago)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El pago no existe."));
    }

    private static void validarOperacion(String medio, boolean cobrado, String operacion, Map<String, String> errores) {
        if (operacion != null && operacion.length() > MAXIMO_OPERACION) {
            errores.put("numeroOperacion", "El número de operación no puede exceder 50 caracteres.");
        } else if (cobrado && medio != null && MEDIOS_CON_OPERACION.contains(medio) && operacion == null) {
            errores.put("numeroOperacion", "Indica el número de operación del pago con " + etiquetaMedio(medio) + ".");
        }
    }

    static String etiquetaMedio(String medio) {
        return switch (medio) {
            case "EFECTIVO" -> "efectivo";
            case "TARJETA" -> "tarjeta";
            case "TRANSFERENCIA" -> "transferencia";
            case "YAPE" -> "Yape";
            case "PLIN" -> "Plin";
            default -> "otro medio";
        };
    }

    private static String valorPermitido(String valor, List<String> permitidos) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        String normalizado = valor.strip().toUpperCase(Locale.ROOT);
        return permitidos.contains(normalizado) ? normalizado : null;
    }

    private static ValidacionPagoException rechazo(String mensaje) {
        return new ValidacionPagoException(Map.of(ValidacionPagoException.GENERAL, mensaje));
    }

    private static String limpiar(String texto) {
        if (texto == null) {
            return null;
        }
        String limpio = texto.strip();
        return limpio.isEmpty() ? null : limpio;
    }
}
