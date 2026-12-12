package com.mentenova.repository;

import com.mentenova.dto.auditoria.AuditoriaFilaDTO;
import com.mentenova.dto.auditoria.FiltroAuditoriaDTO;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Repository
public class AuditoriaRepository {

    private final NamedParameterJdbcTemplate jdbc;
    private final String zona;

    public AuditoriaRepository(NamedParameterJdbcTemplate jdbc, Clock reloj) {
        this.jdbc = jdbc;
        this.zona = reloj.getZone().getId();
    }

    public List<String> entidades() {
        return jdbc.queryForList("SELECT DISTINCT entidad FROM auditoria ORDER BY entidad", new MapSqlParameterSource(),
                String.class);
    }

    public long contar(FiltroAuditoriaDTO filtro) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        Long total = jdbc.queryForObject("SELECT count(*) FROM auditoria a WHERE " + condiciones(filtro, params),
                params, Long.class);
        return total == null ? 0 : total;
    }

    public List<AuditoriaFilaDTO> listar(FiltroAuditoriaDTO filtro, int limite, int desplazamiento) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("limite", limite)
                .addValue("desplazamiento", desplazamiento);
        return jdbc.query("""
                SELECT a.id_auditoria, a.fecha_evento AT TIME ZONE :zona AS fecha, a.entidad, a.id_entidad, a.accion,
                       a.valor_anterior::text AS valor_anterior, a.valor_nuevo::text AS valor_nuevo,
                       COALESCE(u.nombres || ' ' || u.apellidos, 'Sin usuario (proceso o consola)') AS usuario
                FROM auditoria a
                LEFT JOIN usuario u ON u.id_usuario = a.id_usuario
                WHERE """ + " " + condiciones(filtro, params) + """
                 ORDER BY a.fecha_evento DESC, a.id_auditoria DESC
                LIMIT :limite OFFSET :desplazamiento
                """, params, (rs, i) -> new AuditoriaFilaDTO(
                rs.getLong("id_auditoria"),
                rs.getObject("fecha", LocalDateTime.class),
                rs.getString("usuario"),
                rs.getString("entidad"),
                rs.getLong("id_entidad"),
                rs.getString("accion"),
                rs.getString("valor_anterior"),
                rs.getString("valor_nuevo")));
    }

    private String condiciones(FiltroAuditoriaDTO filtro, MapSqlParameterSource params) {
        List<String> condiciones = new ArrayList<>();
        condiciones.add("TRUE");
        params.addValue("zona", zona);
        if (filtro.desde() != null) {
            condiciones.add("(a.fecha_evento AT TIME ZONE :zona)::date >= :desde");
            params.addValue("desde", filtro.desde());
        }
        if (filtro.hasta() != null) {
            condiciones.add("(a.fecha_evento AT TIME ZONE :zona)::date <= :hasta");
            params.addValue("hasta", filtro.hasta());
        }
        if (filtro.entidad() != null) {
            condiciones.add("a.entidad = :entidad");
            params.addValue("entidad", filtro.entidad());
        }
        if (filtro.accion() != null) {
            condiciones.add("a.accion = :accion");
            params.addValue("accion", filtro.accion());
        }
        if (filtro.idEntidad() != null) {
            condiciones.add("a.id_entidad = :idEntidad");
            params.addValue("idEntidad", filtro.idEntidad());
        }
        return String.join(" AND ", condiciones);
    }
}
