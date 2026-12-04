package com.mentenova.repository;

import com.mentenova.dto.notificacion.NotificacionDTO;
import com.mentenova.dto.notificacion.NotificacionPendienteDTO;
import com.mentenova.util.Enmascarar;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Repository
public class NotificacionRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final String zona;

    public NotificacionRepository(NamedParameterJdbcTemplate jdbc, Clock reloj) {
        this.jdbc = jdbc;
        this.zona = reloj.getZone().getId();
    }

    public int generarRecordatorios(OffsetDateTime desde, OffsetDateTime hasta, int horas) {
        return jdbc.update("""
                INSERT INTO notificacion (id_cita, tipo, canal, fecha_programada, estado, destinatario, mensaje)
                SELECT c.id_cita, 'RECORDATORIO',
                       CASE WHEN pa.correo IS NOT NULL THEN 'CORREO' ELSE 'SISTEMA' END,
                       GREATEST(CAST(:desde AS timestamptz),
                                ((c.fecha + c.hora_inicio) AT TIME ZONE :zona) - make_interval(hours => :horas)),
                       'PENDIENTE', pa.correo,
                       'MenteNova: le recordamos su cita del ' || to_char(c.fecha, 'DD/MM/YYYY')
                           || ' a las ' || to_char(c.hora_inicio, 'HH24:MI')
                           || CASE WHEN c.modalidad = 'VIRTUAL' THEN ' (virtual)' ELSE ' (presencial)' END
                           || ' con ' || u.nombres || ' ' || u.apellidos
                           || '. Si no podrá asistir, comuníquese con recepción.'
                FROM cita c
                JOIN estado_cita ec ON ec.id_estado_cita = c.id_estado_cita
                JOIN paciente pa ON pa.id_paciente = c.id_paciente
                JOIN psicologo ps ON ps.id_psicologo = c.id_psicologo
                JOIN usuario u ON u.id_usuario = ps.id_usuario
                WHERE ec.codigo = 'CONFIRMADA'
                  AND ((c.fecha + c.hora_inicio) AT TIME ZONE :zona) > CAST(:desde AS timestamptz)
                  AND ((c.fecha + c.hora_inicio) AT TIME ZONE :zona) <= CAST(:hasta AS timestamptz)
                  AND NOT EXISTS (SELECT 1 FROM notificacion n WHERE n.id_cita = c.id_cita AND n.tipo = 'RECORDATORIO')
                ON CONFLICT DO NOTHING
                """, new MapSqlParameterSource("desde", desde)
                .addValue("hasta", hasta)
                .addValue("horas", horas)
                .addValue("zona", zona));
    }

    public int cancelarDeCitasNoConfirmadas() {
        return jdbc.update("""
                UPDATE notificacion n SET estado = 'CANCELADA'
                FROM cita c JOIN estado_cita ec ON ec.id_estado_cita = c.id_estado_cita
                WHERE n.id_cita = c.id_cita AND n.tipo = 'RECORDATORIO' AND n.estado = 'PENDIENTE'
                  AND ec.codigo <> 'CONFIRMADA'
                """, new MapSqlParameterSource());
    }

    public List<NotificacionPendienteDTO> pendientesParaEnviar(OffsetDateTime ahora, int limite) {
        return jdbc.query("""
                SELECT n.id_notificacion, n.id_cita, n.canal, n.destinatario, n.mensaje
                FROM notificacion n
                WHERE n.tipo = 'RECORDATORIO' AND n.estado = 'PENDIENTE' AND n.fecha_programada <= :ahora
                ORDER BY n.fecha_programada, n.id_notificacion
                LIMIT :limite
                FOR UPDATE SKIP LOCKED
                """, new MapSqlParameterSource("ahora", ahora).addValue("limite", limite),
                (rs, i) -> new NotificacionPendienteDTO(
                        rs.getLong("id_notificacion"),
                        rs.getLong("id_cita"),
                        rs.getString("canal"),
                        rs.getString("destinatario"),
                        rs.getString("mensaje")));
    }

    public void marcarEnviada(Long id, OffsetDateTime cuando) {
        jdbc.update("UPDATE notificacion SET estado = 'ENVIADA', fecha_envio = :cuando WHERE id_notificacion = :id",
                new MapSqlParameterSource("id", id).addValue("cuando", cuando));
    }

    public void marcarError(Long id) {
        jdbc.update("UPDATE notificacion SET estado = 'ERROR' WHERE id_notificacion = :id",
                new MapSqlParameterSource("id", id));
    }

    public List<NotificacionDTO> recientes(int limite) {
        return jdbc.query("""
                SELECT id_notificacion, id_cita, tipo, canal, estado, destinatario,
                       fecha_programada AT TIME ZONE :zona AS fecha_programada,
                       fecha_envio AT TIME ZONE :zona AS fecha_envio
                FROM notificacion
                ORDER BY COALESCE(fecha_envio, fecha_programada) DESC NULLS LAST, id_notificacion DESC
                LIMIT :limite
                """, new MapSqlParameterSource("limite", limite).addValue("zona", zona), (rs, i) -> new NotificacionDTO(
                rs.getLong("id_notificacion"),
                rs.getLong("id_cita"),
                rs.getString("tipo"),
                rs.getString("canal"),
                rs.getString("estado"),
                Enmascarar.correo(rs.getString("destinatario")),
                rs.getObject("fecha_programada", LocalDateTime.class),
                rs.getObject("fecha_envio", LocalDateTime.class)));
    }

    public Map<String, Long> conteoPorEstado() {
        Map<String, Long> conteo = new LinkedHashMap<>();
        for (String estado : List.of("PENDIENTE", "ENVIADA", "ERROR", "CANCELADA")) {
            conteo.put(estado, 0L);
        }
        jdbc.query("SELECT estado, count(*) AS total FROM notificacion GROUP BY estado", rs -> {
            conteo.put(rs.getString("estado"), rs.getLong("total"));
        });
        return conteo;
    }
}
