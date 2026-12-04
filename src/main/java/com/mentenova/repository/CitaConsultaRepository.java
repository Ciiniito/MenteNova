package com.mentenova.repository;

import com.mentenova.dto.cita.AtencionDTO;
import com.mentenova.dto.cita.CitaDTO;
import com.mentenova.dto.cita.CitaDetalleDTO;
import com.mentenova.dto.cita.CitaEstadoDTO;
import com.mentenova.dto.cita.EventoHistorialDTO;
import com.mentenova.dto.cita.FiltroCitaDTO;
import com.mentenova.dto.cita.HistorialCitaDTO;
import com.mentenova.dto.paciente.FormatoPaciente;
import com.mentenova.dto.reporte.OpcionDTO;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Repository
public class CitaConsultaRepository {

    private static final String NOMBRE_SIN_ACENTOS =
            "translate(lower(pa.nombres || ' ' || pa.apellidos), 'áéíóúàèìòùäëïöüâêîôûñç', 'aeiouaeiouaeiouaeiounc')";

    private static final String FROM_CITA = """
            FROM cita c
            JOIN paciente pa ON pa.id_paciente = c.id_paciente
            JOIN psicologo ps ON ps.id_psicologo = c.id_psicologo
            JOIN usuario up ON up.id_usuario = ps.id_usuario
            JOIN estado_cita ec ON ec.id_estado_cita = c.id_estado_cita
            """;

    private static final String CORREO_SISTEMA = "sistema@mentenova.local";

    private final NamedParameterJdbcTemplate jdbc;
    private final String zona;

    public CitaConsultaRepository(NamedParameterJdbcTemplate jdbc, Clock reloj) {
        this.jdbc = jdbc;
        this.zona = reloj.getZone().getId();
    }

    public long contar(FiltroCitaDTO filtro) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        Long total = jdbc.queryForObject("SELECT count(*) " + FROM_CITA + " WHERE " + condiciones(filtro, params),
                params, Long.class);
        return total == null ? 0 : total;
    }

    public List<CitaDTO> listar(FiltroCitaDTO filtro, int limite, int desplazamiento) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limite", limite)
                .addValue("desplazamiento", desplazamiento);
        return jdbc.query("""
                SELECT c.id_cita, c.fecha, c.hora_inicio, c.hora_fin, c.modalidad,
                       pa.id_paciente, pa.nombres AS paciente_nombres, pa.apellidos AS paciente_apellidos,
                       up.nombres || ' ' || up.apellidos AS psicologo,
                       ec.codigo AS estado_codigo, ec.nombre AS estado_nombre
                """ + FROM_CITA + " WHERE " + condiciones(filtro, params) + """
                 ORDER BY c.fecha, c.hora_inicio, c.id_cita
                LIMIT :limite OFFSET :desplazamiento
                """, params, (rs, i) -> new CitaDTO(
                rs.getLong("id_cita"),
                rs.getObject("fecha", LocalDate.class),
                rs.getObject("hora_inicio", LocalTime.class),
                rs.getObject("hora_fin", LocalTime.class),
                rs.getLong("id_paciente"),
                FormatoPaciente.nombreCompleto(rs.getString("paciente_nombres"), rs.getString("paciente_apellidos")),
                rs.getString("psicologo"),
                rs.getString("modalidad"),
                rs.getString("estado_codigo"),
                rs.getString("estado_nombre")));
    }

    public List<OpcionDTO> estados() {
        return jdbc.query("SELECT codigo, nombre FROM estado_cita ORDER BY id_estado_cita",
                (rs, i) -> new OpcionDTO(rs.getString("codigo"), rs.getString("nombre")));
    }

    public List<OpcionDTO> pacientesActivos() {
        return jdbc.query("""
                SELECT id_paciente, nombres, apellidos, tipo_documento, numero_documento
                FROM paciente
                WHERE activo
                ORDER BY apellidos, nombres, id_paciente
                """, (rs, i) -> {
            String nombre = FormatoPaciente.nombreCompleto(rs.getString("nombres"), rs.getString("apellidos"));
            String documento = FormatoPaciente.documento(rs.getString("tipo_documento"), rs.getString("numero_documento"));
            return new OpcionDTO(String.valueOf(rs.getLong("id_paciente")),
                    documento == null ? nombre : nombre + " · " + documento);
        });
    }

    public List<OpcionDTO> psicologosActivos() {
        return jdbc.query("""
                SELECT ps.id_psicologo, u.nombres || ' ' || u.apellidos AS nombre
                FROM psicologo ps
                JOIN usuario u ON u.id_usuario = ps.id_usuario
                WHERE ps.activo AND u.activo
                ORDER BY u.apellidos, u.nombres, ps.id_psicologo
                """, (rs, i) -> new OpcionDTO(String.valueOf(rs.getLong("id_psicologo")), rs.getString("nombre")));
    }

    /** Vacío si el paciente no existe; de lo contrario, indica si está activo. */
    public Optional<Boolean> pacienteActivo(Long idPaciente) {
        return jdbc.queryForList("SELECT activo FROM paciente WHERE id_paciente = :id",
                new MapSqlParameterSource("id", idPaciente), Boolean.class).stream().findFirst();
    }

    /** Vacío si el psicólogo no existe; de lo contrario, indica si su ficha y su cuenta están activas. */
    public Optional<Boolean> psicologoActivo(Long idPsicologo) {
        return jdbc.queryForList("""
                SELECT ps.activo AND u.activo
                FROM psicologo ps JOIN usuario u ON u.id_usuario = ps.id_usuario
                WHERE ps.id_psicologo = :id
                """, new MapSqlParameterSource("id", idPsicologo), Boolean.class).stream().findFirst();
    }

    public Optional<Short> idEstado(String codigo) {
        return jdbc.queryForList("SELECT id_estado_cita FROM estado_cita WHERE codigo = :codigo",
                new MapSqlParameterSource("codigo", codigo), Short.class).stream().findFirst();
    }

    public boolean pacienteTieneCruce(Long idPaciente, LocalDate fecha, LocalTime inicio, LocalTime fin) {
        Boolean existe = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM cita c
                    JOIN estado_cita ec ON ec.id_estado_cita = c.id_estado_cita
                    WHERE c.id_paciente = :idPaciente AND c.fecha = :fecha
                      AND ec.codigo IN ('PENDIENTE', 'CONFIRMADA')
                      AND :inicio < c.hora_fin AND :fin > c.hora_inicio)
                """, new MapSqlParameterSource("idPaciente", idPaciente)
                .addValue("fecha", fecha)
                .addValue("inicio", inicio)
                .addValue("fin", fin), Boolean.class);
        return Boolean.TRUE.equals(existe);
    }

    public void registrarHistorialCreacion(Long idCita, Long idUsuario, Short idEstado, LocalDate fecha, LocalTime hora) {
        jdbc.update("""
                INSERT INTO historial_cita (id_cita, id_usuario, tipo_evento, id_estado_nuevo, fecha_nueva, hora_nueva)
                VALUES (:idCita, :idUsuario, 'CREADA', :idEstado, :fecha, :hora)
                """, new MapSqlParameterSource("idCita", idCita)
                .addValue("idUsuario", idUsuario)
                .addValue("idEstado", idEstado)
                .addValue("fecha", fecha)
                .addValue("hora", hora));
    }

    public void registrarUsuarioAuditoria(Long idUsuario) {
        jdbc.queryForObject("SELECT set_config('app.user_id', :idUsuario, true)",
                new MapSqlParameterSource("idUsuario", String.valueOf(idUsuario)), String.class);
    }

    private static final String SELECT_CITA_ESTADO = """
            SELECT c.id_cita, c.id_paciente, c.id_psicologo, c.id_estado_cita, ec.codigo,
                   c.fecha, c.hora_inicio, c.hora_fin, c.modalidad, c.motivo_administrativo
            FROM cita c
            JOIN estado_cita ec ON ec.id_estado_cita = c.id_estado_cita
            """;

    private static final RowMapper<CitaEstadoDTO> CITA_ESTADO = (rs, i) -> new CitaEstadoDTO(
            rs.getLong("id_cita"),
            rs.getLong("id_paciente"),
            rs.getLong("id_psicologo"),
            rs.getShort("id_estado_cita"),
            rs.getString("codigo"),
            rs.getObject("fecha", LocalDate.class),
            rs.getObject("hora_inicio", LocalTime.class),
            rs.getObject("hora_fin", LocalTime.class),
            rs.getString("modalidad"),
            rs.getString("motivo_administrativo"));

    public Optional<CitaEstadoDTO> bloquear(Long idCita) {
        return jdbc.query(SELECT_CITA_ESTADO + " WHERE c.id_cita = :id FOR UPDATE OF c",
                new MapSqlParameterSource("id", idCita), CITA_ESTADO).stream().findFirst();
    }

    public void actualizarEstado(Long idCita, Short idEstado) {
        jdbc.update("UPDATE cita SET id_estado_cita = :idEstado WHERE id_cita = :id",
                new MapSqlParameterSource("id", idCita).addValue("idEstado", idEstado));
    }

    public void registrarHistorial(EventoHistorialDTO evento) {
        jdbc.update("""
                INSERT INTO historial_cita (id_cita, id_usuario, tipo_evento, id_estado_anterior, id_estado_nuevo,
                                            fecha_anterior, hora_anterior, fecha_nueva, hora_nueva, motivo)
                VALUES (:idCita, :idUsuario, :tipo, :anterior, :nuevo,
                        :fechaAnterior, :horaAnterior, :fechaNueva, :horaNueva, :motivo)
                """, new MapSqlParameterSource("idCita", evento.idCita())
                .addValue("idUsuario", evento.idUsuario())
                .addValue("tipo", evento.tipoEvento())
                .addValue("anterior", evento.idEstadoAnterior())
                .addValue("nuevo", evento.idEstadoNuevo())
                .addValue("fechaAnterior", evento.fechaAnterior())
                .addValue("horaAnterior", evento.horaAnterior())
                .addValue("fechaNueva", evento.fechaNueva())
                .addValue("horaNueva", evento.horaNueva())
                .addValue("motivo", evento.motivo()));
    }

    public Optional<CitaDetalleDTO> detalle(Long idCita) {
        return jdbc.query("""
                SELECT c.id_cita, c.fecha, c.hora_inicio, c.hora_fin, c.modalidad,
                       c.motivo_administrativo, c.observacion,
                       pa.id_paciente, pa.nombres AS paciente_nombres, pa.apellidos AS paciente_apellidos,
                       pa.tipo_documento, pa.numero_documento,
                       ps.id_psicologo, up.nombres || ' ' || up.apellidos AS psicologo,
                       ec.codigo AS estado_codigo, ec.nombre AS estado_nombre,
                       uc.nombres || ' ' || uc.apellidos AS creado_por,
                       c.fecha_creacion AT TIME ZONE :zona AS fecha_creacion
                """ + FROM_CITA + """
                JOIN usuario uc ON uc.id_usuario = c.creado_por
                WHERE c.id_cita = :id
                """, new MapSqlParameterSource("id", idCita).addValue("zona", zona), (rs, i) -> new CitaDetalleDTO(
                rs.getLong("id_cita"),
                rs.getLong("id_paciente"),
                FormatoPaciente.nombreCompleto(rs.getString("paciente_nombres"), rs.getString("paciente_apellidos")),
                FormatoPaciente.documento(rs.getString("tipo_documento"), rs.getString("numero_documento")),
                rs.getLong("id_psicologo"),
                rs.getString("psicologo"),
                rs.getObject("fecha", LocalDate.class),
                rs.getObject("hora_inicio", LocalTime.class),
                rs.getObject("hora_fin", LocalTime.class),
                rs.getString("modalidad"),
                rs.getString("estado_codigo"),
                rs.getString("estado_nombre"),
                rs.getString("motivo_administrativo"),
                rs.getString("observacion"),
                rs.getString("creado_por"),
                rs.getObject("fecha_creacion", LocalDateTime.class))).stream().findFirst();
    }

    public List<HistorialCitaDTO> historial(Long idCita) {
        return jdbc.query("""
                SELECT h.fecha_evento AT TIME ZONE :zona AS fecha_evento, h.tipo_evento,
                       ea.nombre AS estado_anterior, en.nombre AS estado_nuevo,
                       h.fecha_anterior, h.hora_anterior, h.fecha_nueva, h.hora_nueva, h.motivo,
                       u.nombres || ' ' || u.apellidos AS usuario
                FROM historial_cita h
                JOIN usuario u ON u.id_usuario = h.id_usuario
                LEFT JOIN estado_cita ea ON ea.id_estado_cita = h.id_estado_anterior
                LEFT JOIN estado_cita en ON en.id_estado_cita = h.id_estado_nuevo
                WHERE h.id_cita = :id
                ORDER BY h.fecha_evento DESC, h.id_historial DESC
                """, new MapSqlParameterSource("id", idCita).addValue("zona", zona), (rs, i) -> new HistorialCitaDTO(
                rs.getObject("fecha_evento", LocalDateTime.class),
                rs.getString("tipo_evento"),
                rs.getString("estado_anterior"),
                rs.getString("estado_nuevo"),
                rs.getObject("fecha_anterior", LocalDate.class),
                rs.getObject("hora_anterior", LocalTime.class),
                rs.getObject("fecha_nueva", LocalDate.class),
                rs.getObject("hora_nueva", LocalTime.class),
                rs.getString("motivo"),
                rs.getString("usuario")));
    }

    public Optional<AtencionDTO> atencion(Long idCita) {
        return jdbc.query("""
                SELECT atendido, observacion_administrativa, fecha_registro AT TIME ZONE :zona AS fecha_registro
                FROM atencion WHERE id_cita = :id
                """, new MapSqlParameterSource("id", idCita).addValue("zona", zona), (rs, i) -> new AtencionDTO(
                rs.getBoolean("atendido"),
                rs.getString("observacion_administrativa"),
                rs.getObject("fecha_registro", LocalDateTime.class))).stream().findFirst();
    }

    public void guardarAtencion(Long idCita, boolean atendido, String observacion) {
        jdbc.update("""
                INSERT INTO atencion (id_cita, atendido, observacion_administrativa)
                VALUES (:id, :atendido, :observacion)
                ON CONFLICT (id_cita) DO UPDATE
                SET atendido = EXCLUDED.atendido,
                    observacion_administrativa = EXCLUDED.observacion_administrativa,
                    fecha_registro = CURRENT_TIMESTAMP
                """, new MapSqlParameterSource("id", idCita)
                .addValue("atendido", atendido)
                .addValue("observacion", observacion));
    }

    public void corregirAtencion(Long idCita, boolean atendido) {
        jdbc.update("""
                INSERT INTO atencion (id_cita, atendido) VALUES (:id, :atendido)
                ON CONFLICT (id_cita) DO UPDATE SET atendido = EXCLUDED.atendido, fecha_registro = CURRENT_TIMESTAMP
                """, new MapSqlParameterSource("id", idCita).addValue("atendido", atendido));
    }

    public Optional<Long> idUsuarioSistema() {
        return jdbc.queryForList("SELECT id_usuario FROM usuario WHERE LOWER(correo) = :correo",
                new MapSqlParameterSource("correo", CORREO_SISTEMA), Long.class).stream().findFirst();
    }

    public List<CitaEstadoDTO> bloquearPendientesVencidas(LocalDateTime limite, int maximo) {
        return jdbc.query(SELECT_CITA_ESTADO + """
                 WHERE ec.codigo = 'PENDIENTE' AND (c.fecha + c.hora_fin) < :limite
                ORDER BY c.fecha, c.hora_inicio
                LIMIT :maximo
                FOR UPDATE OF c SKIP LOCKED
                """, new MapSqlParameterSource("limite", limite).addValue("maximo", maximo), CITA_ESTADO);
    }

    public long contarConfirmadasVencidas(LocalDateTime limite) {
        Long total = jdbc.queryForObject("""
                SELECT count(*) FROM cita c
                JOIN estado_cita ec ON ec.id_estado_cita = c.id_estado_cita
                WHERE ec.codigo = 'CONFIRMADA' AND (c.fecha + c.hora_fin) < :limite
                """, new MapSqlParameterSource("limite", limite), Long.class);
        return total == null ? 0 : total;
    }

    private String condiciones(FiltroCitaDTO filtro, MapSqlParameterSource params) {
        List<String> condiciones = new ArrayList<>();
        condiciones.add("TRUE");
        if (filtro.fecha() != null) {
            condiciones.add("c.fecha = :fecha");
            params.addValue("fecha", filtro.fecha());
        } else if (filtro.desde() != null) {
            condiciones.add("c.fecha >= :desde");
            params.addValue("desde", filtro.desde());
        }
        if (filtro.estado() != null) {
            condiciones.add("ec.codigo = :estado");
            params.addValue("estado", filtro.estado());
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
