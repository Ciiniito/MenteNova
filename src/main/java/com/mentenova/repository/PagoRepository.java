package com.mentenova.repository;

import com.mentenova.dto.pago.FiltroPagoDTO;
import com.mentenova.dto.pago.PagoDTO;
import com.mentenova.dto.pago.PagoEstadoDTO;
import com.mentenova.dto.pago.PagoFilaDTO;
import com.mentenova.dto.pago.TotalesPagoDTO;
import com.mentenova.dto.paciente.FormatoPaciente;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Repository
public class PagoRepository {

    private static final String NOMBRE_SIN_ACENTOS =
            "translate(lower(pa.nombres || ' ' || pa.apellidos), 'áéíóúàèìòùäëïöüâêîôûñç', 'aeiouaeiouaeiouaeiounc')";

    private static final String FROM_PAGO = """
            FROM pago p
            JOIN cita c ON c.id_cita = p.id_cita
            JOIN paciente pa ON pa.id_paciente = c.id_paciente
            JOIN psicologo ps ON ps.id_psicologo = c.id_psicologo
            JOIN usuario up ON up.id_usuario = ps.id_usuario
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final String zona;

    public PagoRepository(NamedParameterJdbcTemplate jdbc, Clock reloj) {
        this.jdbc = jdbc;
        this.zona = reloj.getZone().getId();
    }

    public List<PagoDTO> porCita(Long idCita) {
        return jdbc.query("""
                SELECT p.id_pago, p.monto, p.medio_pago, p.estado, p.numero_operacion,
                       p.fecha_pago AT TIME ZONE :zona AS fecha_pago,
                       p.fecha_registro AT TIME ZONE :zona AS fecha_registro,
                       u.nombres || ' ' || u.apellidos AS registrado_por
                FROM pago p
                JOIN usuario u ON u.id_usuario = p.registrado_por
                WHERE p.id_cita = :id
                ORDER BY p.fecha_registro DESC, p.id_pago DESC
                """, new MapSqlParameterSource("id", idCita).addValue("zona", zona), (rs, i) -> new PagoDTO(
                rs.getLong("id_pago"),
                rs.getBigDecimal("monto"),
                rs.getString("medio_pago"),
                rs.getString("estado"),
                rs.getObject("fecha_pago", LocalDateTime.class),
                rs.getString("numero_operacion"),
                rs.getString("registrado_por"),
                rs.getObject("fecha_registro", LocalDateTime.class)));
    }

    public Optional<PagoEstadoDTO> bloquear(Long idPago) {
        return jdbc.query("""
                SELECT id_pago, id_cita, monto, medio_pago, estado FROM pago WHERE id_pago = :id FOR UPDATE
                """, new MapSqlParameterSource("id", idPago), (rs, i) -> new PagoEstadoDTO(
                rs.getLong("id_pago"),
                rs.getLong("id_cita"),
                rs.getBigDecimal("monto"),
                rs.getString("medio_pago"),
                rs.getString("estado"))).stream().findFirst();
    }

    public boolean tienePagoActivo(Long idCita) {
        Boolean existe = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM pago WHERE id_cita = :id AND estado IN ('PENDIENTE', 'PAGADO'))
                """, new MapSqlParameterSource("id", idCita), Boolean.class);
        return Boolean.TRUE.equals(existe);
    }

    public Long insertar(Long idCita, BigDecimal monto, String medioPago, String estado, String numeroOperacion,
                         Long registradoPor) {
        return jdbc.queryForObject("""
                INSERT INTO pago (id_cita, monto, medio_pago, estado, fecha_pago, numero_operacion, registrado_por)
                VALUES (:idCita, :monto, :medio, :estado,
                        CASE WHEN :estado = 'PAGADO' THEN CURRENT_TIMESTAMP END, :operacion, :registradoPor)
                RETURNING id_pago
                """, new MapSqlParameterSource("idCita", idCita)
                .addValue("monto", monto)
                .addValue("medio", medioPago)
                .addValue("estado", estado)
                .addValue("operacion", numeroOperacion)
                .addValue("registradoPor", registradoPor), Long.class);
    }

    public void marcarPagado(Long idPago, String numeroOperacion) {
        jdbc.update("""
                UPDATE pago
                SET estado = 'PAGADO', fecha_pago = CURRENT_TIMESTAMP,
                    numero_operacion = COALESCE(:operacion, numero_operacion)
                WHERE id_pago = :id
                """, new MapSqlParameterSource("id", idPago).addValue("operacion", numeroOperacion));
    }

    public void anular(Long idPago) {
        jdbc.update("UPDATE pago SET estado = 'ANULADO' WHERE id_pago = :id", new MapSqlParameterSource("id", idPago));
    }

    public int anularPendientes(Long idCita) {
        return jdbc.update("UPDATE pago SET estado = 'ANULADO' WHERE id_cita = :id AND estado = 'PENDIENTE'",
                new MapSqlParameterSource("id", idCita));
    }

    public int transferirActivos(Long idCitaOrigen, Long idCitaDestino) {
        return jdbc.update("""
                UPDATE pago SET id_cita = :destino
                WHERE id_cita = :origen AND estado IN ('PENDIENTE', 'PAGADO')
                """, new MapSqlParameterSource("origen", idCitaOrigen).addValue("destino", idCitaDestino));
    }

    public void auditarAnulacion(Long idUsuario, Long idPago, String motivo) {
        jdbc.update("""
                INSERT INTO auditoria (id_usuario, entidad, id_entidad, accion, valor_nuevo)
                VALUES (:usuario, 'pago', :id, 'CAMBIO_ESTADO', jsonb_build_object('estado', 'ANULADO', 'motivo', :motivo))
                """, new MapSqlParameterSource("usuario", idUsuario).addValue("id", idPago).addValue("motivo", motivo));
    }

    public long contar(FiltroPagoDTO filtro) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        Long total = jdbc.queryForObject("SELECT count(*) " + FROM_PAGO + " WHERE " + condiciones(filtro, params),
                params, Long.class);
        return total == null ? 0 : total;
    }

    public List<PagoFilaDTO> listar(FiltroPagoDTO filtro, int limite, int desplazamiento) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limite", limite)
                .addValue("desplazamiento", desplazamiento)
                .addValue("zona", zona);
        return jdbc.query("""
                SELECT p.id_pago, p.id_cita, c.fecha, c.hora_inicio,
                       pa.nombres AS paciente_nombres, pa.apellidos AS paciente_apellidos,
                       up.nombres || ' ' || up.apellidos AS psicologo,
                       p.monto, p.medio_pago, p.estado, p.numero_operacion,
                       p.fecha_pago AT TIME ZONE :zona AS fecha_pago,
                       p.fecha_registro AT TIME ZONE :zona AS fecha_registro
                """ + FROM_PAGO + " WHERE " + condiciones(filtro, params) + """
                 ORDER BY p.fecha_registro DESC, p.id_pago DESC
                LIMIT :limite OFFSET :desplazamiento
                """, params, (rs, i) -> new PagoFilaDTO(
                rs.getLong("id_pago"),
                rs.getLong("id_cita"),
                rs.getObject("fecha", LocalDate.class),
                rs.getObject("hora_inicio", LocalTime.class),
                FormatoPaciente.nombreCompleto(rs.getString("paciente_nombres"), rs.getString("paciente_apellidos")),
                rs.getString("psicologo"),
                rs.getBigDecimal("monto"),
                rs.getString("medio_pago"),
                rs.getString("estado"),
                rs.getObject("fecha_pago", LocalDateTime.class),
                rs.getString("numero_operacion"),
                rs.getObject("fecha_registro", LocalDateTime.class)));
    }

    public TotalesPagoDTO totales(FiltroPagoDTO filtro) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(p.monto) FILTER (WHERE p.estado = 'PAGADO'), 0) AS cobrado,
                       COUNT(*) FILTER (WHERE p.estado = 'PAGADO') AS pagados,
                       COALESCE(SUM(p.monto) FILTER (WHERE p.estado = 'PENDIENTE'), 0) AS pendiente,
                       COUNT(*) FILTER (WHERE p.estado = 'PENDIENTE') AS pendientes,
                       COUNT(*) FILTER (WHERE p.estado = 'ANULADO') AS anulados
                """ + FROM_PAGO + " WHERE " + condiciones(filtro, params), params, (rs, i) -> new TotalesPagoDTO(
                rs.getBigDecimal("cobrado"),
                rs.getLong("pagados"),
                rs.getBigDecimal("pendiente"),
                rs.getLong("pendientes"),
                rs.getLong("anulados")));
    }

    private String condiciones(FiltroPagoDTO filtro, MapSqlParameterSource params) {
        List<String> condiciones = new ArrayList<>();
        condiciones.add("TRUE");
        params.addValue("zona", zona);
        if (filtro.desde() != null) {
            condiciones.add("(p.fecha_registro AT TIME ZONE :zona)::date >= :desde");
            params.addValue("desde", filtro.desde());
        }
        if (filtro.hasta() != null) {
            condiciones.add("(p.fecha_registro AT TIME ZONE :zona)::date <= :hasta");
            params.addValue("hasta", filtro.hasta());
        }
        if (filtro.estado() != null) {
            condiciones.add("p.estado = :estado");
            params.addValue("estado", filtro.estado());
        }
        if (filtro.medioPago() != null) {
            condiciones.add("p.medio_pago = :medio");
            params.addValue("medio", filtro.medioPago());
        }
        if (filtro.paciente() != null) {
            List<String> porNombre = new ArrayList<>();
            String[] palabras = filtro.paciente().split("\\s+");
            for (int i = 0; i < palabras.length; i++) {
                porNombre.add(NOMBRE_SIN_ACENTOS + " LIKE :palabra" + i);
                params.addValue("palabra" + i, "%" + escaparLike(palabras[i]) + "%");
            }
            condiciones.add("((" + String.join(" AND ", porNombre) + ") OR lower(pa.numero_documento) LIKE :documento)");
            params.addValue("documento", escaparLike(filtro.paciente().replaceAll("\\s+", "")) + "%");
        }
        return String.join(" AND ", condiciones);
    }

    private static String escaparLike(String texto) {
        return texto.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
