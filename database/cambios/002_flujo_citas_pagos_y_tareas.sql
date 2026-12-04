INSERT INTO usuario (id_rol, nombres, apellidos, correo, password_hash, activo)
SELECT r.id_rol, 'Sistema', 'MenteNova (tareas automáticas)', 'sistema@mentenova.local', '!cuenta-tecnica-sin-acceso', FALSE
FROM rol r
WHERE r.nombre = 'ADMINISTRADOR'
  AND NOT EXISTS (SELECT 1 FROM usuario WHERE LOWER(correo) = 'sistema@mentenova.local');

CREATE OR REPLACE FUNCTION fn_validar_solapamiento_cita()
RETURNS TRIGGER AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM estado_cita
        WHERE id_estado_cita = NEW.id_estado_cita AND codigo IN ('PENDIENTE', 'CONFIRMADA')
    ) THEN
        RETURN NEW;
    END IF;

    IF EXISTS (
        SELECT 1
        FROM cita c
        JOIN estado_cita ec ON ec.id_estado_cita = c.id_estado_cita
        WHERE c.id_psicologo = NEW.id_psicologo
          AND c.fecha = NEW.fecha
          AND c.id_cita <> COALESCE(NEW.id_cita, 0)
          AND ec.codigo IN ('PENDIENTE', 'CONFIRMADA')
          AND NEW.hora_inicio < c.hora_fin
          AND NEW.hora_fin > c.hora_inicio
    ) THEN
        RAISE EXCEPTION 'El psicologo ya posee una cita activa que se solapa con el horario solicitado';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE OR REPLACE FUNCTION fn_proteger_estado_final_cita()
RETURNS TRIGGER AS $$
DECLARE
    v_anterior VARCHAR(20);
    v_nuevo VARCHAR(20);
    v_final BOOLEAN;
BEGIN
    IF NEW.id_estado_cita = OLD.id_estado_cita THEN
        RETURN NEW;
    END IF;
    SELECT codigo, es_final INTO v_anterior, v_final FROM estado_cita WHERE id_estado_cita = OLD.id_estado_cita;
    IF NOT v_final THEN
        RETURN NEW;
    END IF;
    SELECT codigo INTO v_nuevo FROM estado_cita WHERE id_estado_cita = NEW.id_estado_cita;
    IF v_anterior IN ('ATENDIDA', 'NO_ASISTIO') AND v_nuevo IN ('ATENDIDA', 'NO_ASISTIO') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'La cita esta en estado final (%) y no puede pasar a %', v_anterior, v_nuevo;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_cita_estado_final ON cita;

CREATE TRIGGER trg_cita_estado_final
BEFORE UPDATE OF id_estado_cita ON cita
FOR EACH ROW EXECUTE FUNCTION fn_proteger_estado_final_cita();

CREATE UNIQUE INDEX IF NOT EXISTS uq_pago_activo_por_cita
    ON pago (id_cita) WHERE estado IN ('PENDIENTE', 'PAGADO');

CREATE OR REPLACE FUNCTION fn_auditar_pago()
RETURNS TRIGGER AS $$
DECLARE
    v_usuario BIGINT;
BEGIN
    BEGIN
        v_usuario := NULLIF(current_setting('app.user_id', true), '')::BIGINT;
    EXCEPTION WHEN OTHERS THEN
        v_usuario := NULL;
    END;

    INSERT INTO auditoria(id_usuario, entidad, id_entidad, accion, valor_anterior, valor_nuevo)
    VALUES (
        v_usuario,
        'pago',
        COALESCE(NEW.id_pago, OLD.id_pago),
        TG_OP,
        CASE WHEN TG_OP IN ('UPDATE', 'DELETE') THEN to_jsonb(OLD) ELSE NULL END,
        CASE WHEN TG_OP IN ('INSERT', 'UPDATE') THEN to_jsonb(NEW) ELSE NULL END
    );

    RETURN COALESCE(NEW, OLD);
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_auditoria_pago ON pago;

CREATE TRIGGER trg_auditoria_pago
AFTER INSERT OR UPDATE OR DELETE ON pago
FOR EACH ROW EXECUTE FUNCTION fn_auditar_pago();

CREATE UNIQUE INDEX IF NOT EXISTS uq_notificacion_recordatorio
    ON notificacion (id_cita) WHERE tipo = 'RECORDATORIO';
