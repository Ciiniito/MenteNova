#!/usr/bin/env bash
# =============================================================================
# MenteNova - copia de seguridad de PostgreSQL (Linux)
#
# 1. Genera $BACKUP_DIR/<base>_YYYYMMDD_HHMMSS.dump con pg_dump -Fc. Primero escribe
#    un archivo .tmp y solo lo renombra a .dump si todo salio bien, asi una ejecucion
#    fallida nunca deja un .dump truncado.
# 2. Verifica el archivo con pg_restore --list (falla si esta vacio o no se puede leer).
# 3. Borra los backups <base>_YYYYMMDD_HHMMSS.dump con mas de RETENCION_DIAS dias.
#    Solo se ejecuta si el backup nuevo es valido. RETENCION_DIAS=0 desactiva la limpieza.
# 4. Agrega una linea de resumen a $BACKUP_DIR/backup.log en cada ejecucion.
# Codigo de salida: 0 si todo salio bien, 1 si algo fallo (cron puede avisar por correo).
#
# Variables de entorno (valor por defecto):
#   PGHOST=localhost  PGPORT=5432  PGDATABASE=mentenova  PGUSER=mentenova_app
#   BACKUP_DIR=/var/backups/mentenova  RETENCION_DIAS=14
#
# Clave: este script NUNCA la recibe como argumento ni la muestra. Usa una de estas:
#   - ~/.pgpass del usuario que ejecuta el script (recomendado para cron), con permisos 600:
#       echo 'localhost:5432:mentenova:mentenova_app:TU_CLAVE' >> ~/.pgpass
#       chmod 600 ~/.pgpass
#   - la variable de entorno PGPASSWORD (visible para otros procesos del mismo usuario).
# pg_dump se ejecuta con -w: si no hay clave falla de inmediato en lugar de quedarse esperando.
#
# Uso:
#   ./backup_postgres.sh
#   BACKUP_DIR=/srv/backups RETENCION_DIAS=30 ./backup_postgres.sh
# =============================================================================
set -euo pipefail

PGHOST="${PGHOST:-localhost}"
PGPORT="${PGPORT:-5432}"
PGDATABASE="${PGDATABASE:-mentenova}"
PGUSER="${PGUSER:-mentenova_app}"
BACKUP_DIR="${BACKUP_DIR:-/var/backups/mentenova}"
RETENCION_DIAS="${RETENCION_DIAS:-14}"

# Los backups tienen datos personales de pacientes: solo el dueno puede leerlos.
umask 077

inicio=$(date +%s)
temporal=''
archivo_guardado='-'
tamano='-'
eliminados=0
detalle=''

paso() { printf '\n==> %s\n' "$1"; }
ok() { printf '    [OK] %s\n' "$1"; }
info() { printf '    %s\n' "$1"; }
aviso() { printf '    [AVISO] %s\n' "$1"; }

# Guarda el motivo del error (en una sola linea) y termina con codigo 1.
fallar() {
    detalle=$(printf '%s' "$1" | tr '\r\n|' '   ')
    exit 1
}

primera_linea() { printf '%s\n' "$1" | tr -d '\r' | grep -m 1 -v '^[[:space:]]*$' || true; }

formato_tamano() {
    LC_ALL=C awk -v b="$1" 'BEGIN { if (b >= 1048576) printf "%.2f MB", b / 1048576; else printf "%.1f KB", b / 1024 }'
}

# Se ejecuta siempre al salir: limpia el .tmp y escribe la linea del log.
finalizar() {
    local codigo=$?
    trap - EXIT
    set +e
    if [ -n "$temporal" ] && [ -f "$temporal" ]; then
        rm -f -- "$temporal"
    fi
    local resultado=OK
    if [ "$codigo" -ne 0 ]; then
        codigo=1
        resultado=ERROR
        [ -n "$detalle" ] || detalle="fallo inesperado (codigo $codigo)"
    fi
    local linea
    linea="$(date '+%Y-%m-%d %H:%M:%S') | $resultado | $archivo_guardado | $tamano | $(($(date +%s) - inicio)) s | eliminados: $eliminados"
    [ -z "$detalle" ] || linea="$linea | $detalle"
    if [ -d "$BACKUP_DIR" ]; then
        printf '%s\n' "$linea" >>"$BACKUP_DIR/backup.log" || aviso "No se pudo escribir en $BACKUP_DIR/backup.log"
    else
        aviso 'No se escribio el log porque la carpeta de destino no esta disponible.'
    fi
    if [ "$codigo" -eq 0 ]; then
        printf '\nListo: %s (%s).\n' "$archivo_guardado" "$tamano"
    else
        printf '\nERROR: %s\n' "$detalle" >&2
    fi
    exit "$codigo"
}
trap finalizar EXIT
trap 'detalle="${detalle:-fallo el comando de la linea $LINENO}"' ERR

[[ "$PGDATABASE" =~ ^[A-Za-z0-9_-]+$ ]] || fallar "Nombre de base no valido: $PGDATABASE"
[[ "$RETENCION_DIAS" =~ ^[0-9]+$ ]] || fallar "RETENCION_DIAS debe ser un numero entero: $RETENCION_DIAS"

echo 'MenteNova - copia de seguridad de PostgreSQL'

paso '1/4 Herramientas y carpeta de destino'
for programa in pg_dump pg_restore; do
    command -v "$programa" >/dev/null 2>&1 || fallar "No se encontro $programa. Instala el cliente de PostgreSQL (postgresql-client) o agrega su carpeta bin al PATH."
done
info "pg_dump: $(command -v pg_dump)"
if [ ! -d "$BACKUP_DIR" ]; then
    mkdir -p -- "$BACKUP_DIR" || fallar "No se pudo crear la carpeta $BACKUP_DIR"
    ok "Carpeta creada: $BACKUP_DIR"
fi
info "Servidor: $PGHOST:$PGPORT | Base: $PGDATABASE | Usuario: $PGUSER"
info "Carpeta: $BACKUP_DIR | Retencion: $RETENCION_DIAS dias"

nombre_archivo="${PGDATABASE}_$(date +%Y%m%d_%H%M%S).dump"
archivo_final="$BACKUP_DIR/$nombre_archivo"
[ ! -e "$archivo_final" ] || fallar "Ya existe $nombre_archivo; vuelve a intentarlo en unos segundos."
temporal="$archivo_final.tmp"

paso "2/4 pg_dump de $PGDATABASE"
if ! salida=$(pg_dump -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$PGDATABASE" -w -Fc -f "$temporal" 2>&1); then
    printf '%s\n' "$salida" | sed 's/^/    /' >&2
    mensaje="pg_dump fallo: $(primera_linea "$salida")"
    if printf '%s' "$salida" | grep -qiE 'password|contrase'; then
        mensaje="$mensaje (configura la clave en ~/.pgpass o PGPASSWORD)"
    fi
    fallar "$mensaje"
fi
[ -s "$temporal" ] || fallar 'pg_dump genero un archivo vacio.'
bytes=$(wc -c <"$temporal" | tr -d '[:space:]')
ok "Volcado generado ($(formato_tamano "$bytes"))."

paso '3/4 Verificacion con pg_restore --list'
if ! lista=$(pg_restore --list "$temporal" 2>&1); then
    printf '%s\n' "$lista" | sed 's/^/    /' >&2
    fallar "pg_restore --list fallo: $(primera_linea "$lista")"
fi
lista=$(printf '%s\n' "$lista" | tr -d '\r')
entradas=$(printf '%s\n' "$lista" | awk '!/^;/ && NF { n++ } END { print n + 0 }')
tablas_datos=$(printf '%s\n' "$lista" | awk '/ TABLE DATA / { n++ } END { print n + 0 }')
[ "$entradas" -gt 0 ] || fallar 'El backup no contiene objetos (pg_restore --list no lista nada).'
ok "$entradas objetos en el indice, $tablas_datos tablas con datos."

mv -- "$temporal" "$archivo_final"
temporal=''
archivo_guardado="$nombre_archivo"
tamano=$(formato_tamano "$bytes")
ok "Backup guardado: $archivo_final"

paso '4/4 Retencion'
if [ "$RETENCION_DIAS" -eq 0 ]; then
    info 'Limpieza desactivada (RETENCION_DIAS=0).'
else
    # Solo archivos <base>_YYYYMMDD_HHMMSS.dump de esta base. find -mtime +N significa "N+1 dias
    # completos o mas", por eso se usa RETENCION_DIAS-1: borra lo que tiene RETENCION_DIAS dias o mas.
    patron="${PGDATABASE}_[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]_[0-9][0-9][0-9][0-9][0-9][0-9].dump"
    while IFS= read -r -d '' viejo; do
        rm -f -- "$viejo"
        eliminados=$((eliminados + 1))
        info "Eliminado: $(basename -- "$viejo")"
    done < <(find "$BACKUP_DIR" -maxdepth 1 -type f -name "$patron" -mtime +"$((RETENCION_DIAS - 1))" -print0)
    ok "$eliminados backups con mas de $RETENCION_DIAS dias eliminados."
fi
