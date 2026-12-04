#!/usr/bin/env bash
# =============================================================================
# MenteNova - prueba de restauracion de un backup (Linux)
#
# 1. Toma el archivo indicado, o con --ultimo el backup mas reciente de --dir.
# 2. Borra y vuelve a crear la base destino (por defecto mentenova_restore_test) con dueno --dueno.
# 3. Restaura con pg_restore --no-owner --role=<dueno> --exit-on-error.
# 4. Verifica: las 15 tablas del APF2, conteo de filas (usuario, paciente, cita, pago, auditoria),
#    triggers trg_cita_anti_solapamiento y trg_auditoria_cita, y que las tablas sean del dueno.
# 5. Con --eliminar borra la base de prueba al final (solo si todas las verificaciones pasan).
#
# Nunca toca la base de produccion (mentenova) salvo que se agregue --forzar de forma explicita.
# Las bases del sistema (postgres, template0, template1) nunca se aceptan como destino.
#
# Clave del administrador (postgres): ~/.pgpass (permisos 600) o la variable PGPASSWORD.
# Nunca se pasa como argumento ni se muestra. psql y pg_restore se ejecutan con -w.
#
# Uso:
#   ./restaurar_backup.sh --ultimo --eliminar
#   ./restaurar_backup.sh /var/backups/mentenova/mentenova_20261204_020000.dump
# =============================================================================
set -euo pipefail

PGHOST="${PGHOST:-localhost}"
PGPORT="${PGPORT:-5432}"
BACKUP_DIR="${BACKUP_DIR:-/var/backups/mentenova}"
BASE_ORIGEN="${BASE_ORIGEN:-mentenova}"
DESTINO="${DESTINO:-mentenova_restore_test}"
ADMIN_USER="${ADMIN_USER:-postgres}"
DUENO="${DUENO:-mentenova_app}"

BASE_PRODUCCION='mentenova'
BASES_SISTEMA=(postgres template0 template1)
TABLAS_APF2=(rol usuario paciente psicologo especialidad psicologo_especialidad disponibilidad
    excepcion_disponibilidad estado_cita cita historial_cita atencion pago notificacion auditoria)
TABLAS_CONTEO=(usuario paciente cita pago auditoria)
TRIGGERS_ESPERADOS=(trg_cita_anti_solapamiento trg_auditoria_cita)

uso() {
    cat <<'EOF'
Uso: restaurar_backup.sh [opciones] ARCHIVO.dump
     restaurar_backup.sh [opciones] --ultimo

Opciones:
  --ultimo               Usa el backup <base-origen>_YYYYMMDD_HHMMSS.dump mas reciente de --dir.
  --dir DIR              Carpeta de backups (BACKUP_DIR, por defecto /var/backups/mentenova).
  --base-origen NOMBRE   Prefijo de los backups (BASE_ORIGEN, por defecto mentenova).
  --destino NOMBRE       Base de prueba (DESTINO, por defecto mentenova_restore_test).
  --usuario-admin NOMBRE Superusuario que crea la base (ADMIN_USER, por defecto postgres).
  --dueno NOMBRE         Rol dueno de la base restaurada (DUENO, por defecto mentenova_app).
  --forzar               Permite usar la base de produccion como destino (la BORRA).
  --eliminar             Borra la base de prueba al terminar si todo salio bien.
  -h, --ayuda            Muestra esta ayuda.

Servidor: PGHOST (localhost) y PGPORT (5432). Clave: ~/.pgpass o PGPASSWORD.
EOF
}

paso() { printf '\n==> %s\n' "$1"; }
ok() { printf '    [OK] %s\n' "$1"; }
info() { printf '    %s\n' "$1"; }
aviso() { printf '    [AVISO] %s\n' "$1"; }
fallar() { printf '\nERROR: %s\n' "$1" >&2; exit 1; }
# Cualquier otro comando que falle (por ejemplo psql) termina con codigo 1 y su linea.
trap 'fallar "fallo el comando de la linea $LINENO (revisa el mensaje anterior)"' ERR

archivo=''
ultimo=0
forzar=0
eliminar=0
while [ $# -gt 0 ]; do
    case "$1" in
        --ultimo) ultimo=1 ;;
        --dir) BACKUP_DIR="${2:?Falta el valor de --dir}"; shift ;;
        --base-origen) BASE_ORIGEN="${2:?Falta el valor de --base-origen}"; shift ;;
        --destino) DESTINO="${2:?Falta el valor de --destino}"; shift ;;
        --usuario-admin) ADMIN_USER="${2:?Falta el valor de --usuario-admin}"; shift ;;
        --dueno) DUENO="${2:?Falta el valor de --dueno}"; shift ;;
        --forzar) forzar=1 ;;
        --eliminar) eliminar=1 ;;
        -h | --ayuda) uso; exit 0 ;;
        -*) uso >&2; fallar "Opcion desconocida: $1" ;;
        *)
            [ -z "$archivo" ] || fallar 'Indica un solo archivo.'
            archivo="$1"
            ;;
    esac
    shift
done

# Ejecuta psql como administrador sobre la base indicada (sin mensajes NOTICE).
psql_admin() {
    local base="$1"
    shift
    PGOPTIONS="${PGOPTIONS:-} -c client_min_messages=warning" \
        psql -h "$PGHOST" -p "$PGPORT" -U "$ADMIN_USER" -d "$base" -w -X -q -v ON_ERROR_STOP=1 "$@"
}
# Devuelve el resultado sin formato. Quita \r por si corre en Git Bash (Windows).
valor() { psql_admin "$1" -At -c "$2" | tr -d '\r'; }
unir() { local IFS=","; printf '%s' "$*" | sed 's/,/, /g'; }
lista_sql() { printf "'%s'," "$@" | sed 's/,$//'; }

identificador='^[a-z_][a-z0-9_]*$'
[[ "$DESTINO" =~ $identificador ]] || fallar "Valor no valido para --destino: $DESTINO (usa minusculas, numeros y _)."
[[ "$DUENO" =~ $identificador ]] || fallar "Valor no valido para --dueno: $DUENO"
[[ "$ADMIN_USER" =~ $identificador ]] || fallar "Valor no valido para --usuario-admin: $ADMIN_USER"
[[ "$BASE_ORIGEN" =~ ^[A-Za-z0-9_-]+$ ]] || fallar "Valor no valido para --base-origen: $BASE_ORIGEN"

# Proteccion de la base de produccion: esta prueba BORRA la base destino.
for sistema in "${BASES_SISTEMA[@]}"; do
    [ "$DESTINO" != "$sistema" ] || fallar "No se puede restaurar sobre la base del sistema '$DESTINO'."
done
es_produccion=0
if [ "$DESTINO" = "$BASE_PRODUCCION" ] || [ "$DESTINO" = "$(printf '%s' "$BASE_ORIGEN" | tr '[:upper:]' '[:lower:]')" ]; then
    es_produccion=1
fi
if [ "$es_produccion" -eq 1 ] && [ "$forzar" -ne 1 ]; then
    fallar "La base destino '$DESTINO' es la base de produccion y esta prueba la BORRARIA. Usa otra base (por defecto mentenova_restore_test) o agrega --forzar si de verdad quieres reemplazarla."
fi
if [ "$es_produccion" -eq 1 ] && [ "$eliminar" -eq 1 ]; then
    fallar 'No se puede usar --eliminar cuando el destino es la base de produccion.'
fi
if [ -n "$archivo" ] && [ "$ultimo" -eq 1 ]; then fallar 'Indica un archivo o --ultimo, no ambos.'; fi
if [ -z "$archivo" ] && [ "$ultimo" -eq 0 ]; then uso >&2; fallar 'Indica el archivo .dump a restaurar o usa --ultimo.'; fi

echo 'MenteNova - prueba de restauracion de backup'
[ "$es_produccion" -eq 0 ] || aviso "--forzar: se va a BORRAR y reemplazar la base de produccion '$DESTINO'."

paso '1/5 Archivo de backup'
for programa in psql pg_restore; do
    command -v "$programa" >/dev/null 2>&1 || fallar "No se encontro $programa. Instala el cliente de PostgreSQL o agrega su carpeta bin al PATH."
done
if [ "$ultimo" -eq 1 ]; then
    [ -d "$BACKUP_DIR" ] || fallar "No existe la carpeta de backups: $BACKUP_DIR"
    patron="${BASE_ORIGEN}_[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]_[0-9][0-9][0-9][0-9][0-9][0-9].dump"
    archivo=$(find "$BACKUP_DIR" -maxdepth 1 -type f -name "$patron" | sort | tail -n 1)
    [ -n "$archivo" ] || fallar "No hay backups ${BASE_ORIGEN}_YYYYMMDD_HHMMSS.dump en $BACKUP_DIR"
fi
[ -f "$archivo" ] || fallar "No existe el archivo: $archivo"
[ -s "$archivo" ] || fallar "El archivo esta vacio: $archivo"
if ! lista=$(pg_restore --list "$archivo" 2>&1); then
    printf '%s\n' "$lista" | sed 's/^/    /' >&2
    fallar 'pg_restore no puede leer el archivo (no es un backup valido o esta danado).'
fi
entradas=$(printf '%s\n' "$lista" | tr -d '\r' | awk '!/^;/ && NF { n++ } END { print n + 0 }')
[ "$entradas" -gt 0 ] || fallar 'El backup no contiene objetos (pg_restore --list no lista nada).'
ok "$(basename -- "$archivo") ($(wc -c <"$archivo" | tr -d '[:space:]') bytes, $entradas objetos)"

paso '2/5 Conexion con el servidor'
version=$(valor postgres 'SHOW server_version') || fallar "No se pudo conectar como $ADMIN_USER a $PGHOST:$PGPORT. Revisa el servicio y la clave (~/.pgpass o PGPASSWORD)."
ok "PostgreSQL $version en $PGHOST:$PGPORT (usuario $ADMIN_USER)"
[ "$(valor postgres "SELECT count(*) FROM pg_roles WHERE rolname = '$DUENO'")" != '0' ] ||
    fallar "No existe el rol $DUENO. Crealo antes de restaurar."
ok "El rol $DUENO existe."

paso "3/5 Recrear la base $DESTINO"
psql_admin postgres -c "DROP DATABASE IF EXISTS $DESTINO WITH (FORCE)" >/dev/null
psql_admin postgres -c "CREATE DATABASE $DESTINO OWNER $DUENO TEMPLATE template0" >/dev/null
ok "Base $DESTINO creada (dueno: $DUENO)."

paso '4/5 pg_restore'
inicio=$(date +%s)
if ! salida=$(pg_restore -h "$PGHOST" -p "$PGPORT" -U "$ADMIN_USER" -d "$DESTINO" -w \
    --no-owner --role="$DUENO" --exit-on-error "$archivo" 2>&1); then
    printf '%s\n' "$salida" | sed 's/^/    /' >&2
    fallar "pg_restore fallo. La base $DESTINO se conserva para revisarla."
fi
ok "Restauracion completa en $(($(date +%s) - inicio)) s."

paso '5/5 Verificaciones'
problemas=()

existentes=$(valor "$DESTINO" "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE' AND table_name IN ($(lista_sql "${TABLAS_APF2[@]}"))")
faltan=()
for tabla in "${TABLAS_APF2[@]}"; do
    grep -qx -- "$tabla" <<<"$existentes" || faltan+=("$tabla")
done
if [ "${#faltan[@]}" -eq 0 ]; then ok "Las ${#TABLAS_APF2[@]} tablas del APF2 existen."; else problemas+=("Faltan tablas: $(unir "${faltan[@]}")"); fi

consulta=''
for tabla in "${TABLAS_CONTEO[@]}"; do
    grep -qx -- "$tabla" <<<"$existentes" || continue
    consulta="${consulta:+$consulta UNION ALL }SELECT '$tabla', count(*) FROM $tabla"
done
total=0
if [ -n "$consulta" ]; then
    while IFS='|' read -r tabla filas; do
        [ -n "$tabla" ] || continue
        total=$((total + filas))
        printf '    %-10s %8s filas\n' "$tabla" "$filas"
    done <<<"$(valor "$DESTINO" "$consulta")"
fi
[ "$total" -gt 0 ] || aviso 'Las tablas principales estan vacias. Revisa si el backup era de una base sin datos.'

triggers=$(valor "$DESTINO" "SELECT tgname FROM pg_trigger WHERE NOT tgisinternal AND tgname IN ($(lista_sql "${TRIGGERS_ESPERADOS[@]}"))")
faltan_triggers=()
for trigger in "${TRIGGERS_ESPERADOS[@]}"; do
    grep -qx -- "$trigger" <<<"$triggers" || faltan_triggers+=("$trigger")
done
if [ "${#faltan_triggers[@]}" -eq 0 ]; then ok "Triggers presentes: $(unir "${TRIGGERS_ESPERADOS[@]}")."; else problemas+=("Faltan triggers: $(unir "${faltan_triggers[@]}")"); fi

ajenas=$(valor "$DESTINO" "SELECT string_agg(tablename, ', ') FROM pg_tables WHERE schemaname = 'public' AND tableowner <> '$DUENO'")
if [ -z "$ajenas" ]; then ok "Todas las tablas pertenecen a $DUENO."; else problemas+=("Tablas con otro dueno: $ajenas"); fi

if [ "${#problemas[@]}" -gt 0 ]; then
    for problema in "${problemas[@]}"; do printf '    [FALLA] %s\n' "$problema" >&2; done
    fallar "La verificacion encontro ${#problemas[@]} problema(s). La base $DESTINO se conserva para revisarla."
fi

if [ "$eliminar" -eq 1 ]; then
    paso "Eliminar la base de prueba $DESTINO"
    psql_admin postgres -c "DROP DATABASE $DESTINO WITH (FORCE)" >/dev/null
    ok "Base $DESTINO eliminada."
else
    info "La base $DESTINO queda disponible. Usa --eliminar para borrarla al terminar."
fi

printf '\nListo: el backup %s se restaura correctamente.\n' "$(basename -- "$archivo")"
