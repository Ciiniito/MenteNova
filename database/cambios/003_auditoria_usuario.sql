CREATE OR REPLACE FUNCTION fn_auditar_usuario()
RETURNS TRIGGER AS $$
DECLARE
    v_usuario BIGINT;
    v_anterior JSONB;
    v_nuevo JSONB;
BEGIN
    BEGIN
        v_usuario := NULLIF(current_setting('app.user_id', true), '')::BIGINT;
    EXCEPTION WHEN OTHERS THEN
        v_usuario := NULL;
    END;

    IF TG_OP = 'DELETE' AND v_usuario = OLD.id_usuario THEN
        v_usuario := NULL;
    END IF;

    IF TG_OP IN ('UPDATE', 'DELETE') THEN
        v_anterior := to_jsonb(OLD) - 'password_hash';
    END IF;
    IF TG_OP IN ('INSERT', 'UPDATE') THEN
        v_nuevo := to_jsonb(NEW) - 'password_hash';
    END IF;
    IF TG_OP = 'UPDATE' THEN
        IF NEW.password_hash IS DISTINCT FROM OLD.password_hash THEN
            v_nuevo := v_nuevo || jsonb_build_object('clave_cambiada', true);
        END IF;
        IF (v_nuevo - 'fecha_actualizacion') = (v_anterior - 'fecha_actualizacion') THEN
            RETURN NEW;
        END IF;
    END IF;

    INSERT INTO auditoria(id_usuario, entidad, id_entidad, accion, valor_anterior, valor_nuevo)
    VALUES (v_usuario, 'usuario', COALESCE(NEW.id_usuario, OLD.id_usuario), TG_OP, v_anterior, v_nuevo);

    RETURN COALESCE(NEW, OLD);
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_auditoria_usuario ON usuario;

CREATE TRIGGER trg_auditoria_usuario
AFTER INSERT OR UPDATE OR DELETE ON usuario
FOR EACH ROW EXECUTE FUNCTION fn_auditar_usuario();
