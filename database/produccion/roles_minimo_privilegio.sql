\if :{?app}
\else
  \echo 'Falta el parametro:  -v app=<rol de la aplicacion>'
  \quit
\endif

SELECT set_config('mentenova.rol_app', :'app', false) AS rol_aplicacion;

DO $$
DECLARE
    v_app text := current_setting('mentenova.rol_app');
    v_base text := current_database();
    t text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = v_app) THEN
        RAISE EXCEPTION 'El rol % no existe. Crealo primero con CREATE ROLE ... LOGIN.', v_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = v_app AND (rolsuper OR rolcreatedb OR rolcreaterole)) THEN
        RAISE EXCEPTION 'El rol % tiene privilegios de administracion (superuser/createdb/createrole).', v_app;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_tables WHERE schemaname = 'public' AND tableowner = v_app) THEN
        RAISE EXCEPTION 'El rol % es dueno de tablas: un dueno siempre puede alterarlas. Usa un rol dueno distinto.', v_app;
    END IF;

    EXECUTE 'REVOKE CREATE ON SCHEMA public FROM PUBLIC';
    EXECUTE format('REVOKE ALL ON DATABASE %I FROM PUBLIC', v_base);
    EXECUTE format('REVOKE ALL ON SCHEMA public FROM %I', v_app);
    EXECUTE format('REVOKE ALL ON ALL TABLES IN SCHEMA public FROM %I', v_app);
    EXECUTE format('REVOKE ALL ON ALL SEQUENCES IN SCHEMA public FROM %I', v_app);
    EXECUTE format('GRANT CONNECT ON DATABASE %I TO %I', v_base, v_app);
    EXECUTE format('GRANT USAGE ON SCHEMA public TO %I', v_app);

    EXECUTE format('GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA public TO %I', v_app);
    EXECUTE format('GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO %I', v_app);
    EXECUTE format('GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO %I', v_app);

    FOREACH t IN ARRAY ARRAY['disponibilidad', 'excepcion_disponibilidad', 'psicologo', 'psicologo_especialidad', 'usuario'] LOOP
        EXECUTE format('GRANT DELETE ON public.%I TO %I', t, v_app);
    END LOOP;

    FOREACH t IN ARRAY ARRAY['rol', 'estado_cita'] LOOP
        EXECUTE format('REVOKE INSERT, UPDATE ON public.%I FROM %I', t, v_app);
    END LOOP;

    FOREACH t IN ARRAY ARRAY['auditoria', 'historial_cita'] LOOP
        EXECUTE format('REVOKE UPDATE ON public.%I FROM %I', t, v_app);
    END LOOP;

    IF to_regclass('public.control_cambios') IS NOT NULL THEN
        EXECUTE format('REVOKE ALL ON public.control_cambios FROM %I', v_app);
    END IF;
END $$;

SELECT table_name AS tabla, string_agg(privilege_type, ', ' ORDER BY privilege_type) AS privilegios
  FROM information_schema.role_table_grants
 WHERE grantee = :'app' AND table_schema = 'public'
 GROUP BY table_name
 ORDER BY table_name;
