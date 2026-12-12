#!/usr/bin/env bash
# ============================================================================
# MenteNova - inicialización de la base en el contenedor de PostgreSQL.
# La imagen oficial lo ejecuta UNA sola vez, cuando el volumen de datos está vacío.
# Sigue el modelo de Docs/GUIA_DESPLIEGUE.md:
#   - mentenova_owner: dueño de tablas y triggers; solo aplica scripts.
#   - mentenova_app:   usuario de la aplicación con privilegios mínimos.
# ============================================================================
set -euo pipefail

readonly DIR_SQL=/mentenova/database
readonly BASE=mentenova
readonly DUENO=mentenova_owner
readonly APP=mentenova_app

: "${MENTENOVA_OWNER_PASSWORD:?Falta MENTENOVA_OWNER_PASSWORD}"
: "${MENTENOVA_APP_PASSWORD:?Falta MENTENOVA_APP_PASSWORD}"
CARGAR_DEMO="${MENTENOVA_DATOS_DEMO:-true}"

log() { echo "[mentenova-init] $*"; }

como_postgres() {
    psql -v ON_ERROR_STOP=1 -X -q --username "$POSTGRES_USER" --dbname postgres "$@"
}

como_dueno() {
    PGPASSWORD="$MENTENOVA_OWNER_PASSWORD" psql -v ON_ERROR_STOP=1 -X -q \
        --username "$DUENO" --dbname "$BASE" "$@"
}

# Igual que actualizar_base_local.ps1: SHA-256 del contenido con saltos de línea LF.
checksum() { tr -d '\r' < "$1" | sha256sum | cut -d' ' -f1; }

aplicar_carpeta() {
    local carpeta="$1" prefijo="$2" archivo nombre
    for archivo in "$DIR_SQL/$carpeta"/*.sql; do
        [ -e "$archivo" ] || continue
        nombre="$prefijo/$(basename "$archivo")"
        # El nombre se inserta en SQL: solo se aceptan caracteres seguros (misma regla que el .ps1).
        if [[ ! "$(basename "$archivo")" =~ ^[A-Za-z0-9_.-]+$ ]]; then
            log "Nombre de script no válido: $nombre"; exit 1
        fi
        log "Aplicando $nombre"
        como_dueno -1 -c 'SET client_min_messages = warning' -f "$archivo" \
            -c "INSERT INTO control_cambios (nombre, checksum) VALUES ('$nombre', '$(checksum "$archivo")')"
    done
}

log "Creando roles $DUENO y $APP y la base $BASE"
como_postgres -v clave_dueno="$MENTENOVA_OWNER_PASSWORD" -v clave_app="$MENTENOVA_APP_PASSWORD" <<'SQL'
CREATE ROLE mentenova_owner LOGIN PASSWORD :'clave_dueno';
CREATE ROLE mentenova_app LOGIN PASSWORD :'clave_app' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE mentenova OWNER mentenova_owner ENCODING 'UTF8';
SQL

log "Creando las tablas del APF2 (mentenova_schema.sql)"
como_dueno -f "$DIR_SQL/mentenova_schema.sql"
como_dueno -c "CREATE TABLE control_cambios (
    nombre VARCHAR(200) PRIMARY KEY,
    checksum VARCHAR(64) NOT NULL,
    aplicado_por VARCHAR(100) NOT NULL DEFAULT CURRENT_USER,
    aplicado_en TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP)"

aplicar_carpeta cambios cambios

if [ "$CARGAR_DEMO" = "true" ]; then
    log "Cargando datos de demostración"
    como_dueno -f "$DIR_SQL/reportes_datos_demo.sql"
    aplicar_carpeta demo demo
else
    log "Sin datos demo: se crea solo el administrador inicial (data.sql)"
    como_dueno -f /mentenova/data.sql
fi

log "Aplicando permisos mínimos a $APP"
como_dueno -v app="$APP" -f "$DIR_SQL/produccion/roles_minimo_privilegio.sql" > /dev/null

log "Base lista: $(como_dueno -At -c "SELECT (SELECT count(*) FROM usuario) || ' usuarios, ' || (SELECT count(*) FROM cita) || ' citas, ' || (SELECT count(*) FROM control_cambios) || ' scripts registrados'")"
