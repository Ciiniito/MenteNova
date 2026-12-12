#!/usr/bin/env bash
# Prueba de humo del despliegue con Docker Compose (app + PostgreSQL + Caddy).
# Comprueba lo que debe cumplir el despliegue, no solo que los contenedores arrancaron.
# Uso: bash .github/scripts/verificar_despliegue.sh [https://localhost]
set -euo pipefail

BASE="${1:-https://localhost}"
APP="$BASE/mentenova"
HTTP_BASE="${BASE/https:/http:}"
readonly LIMITE_POR_MINUTO="${LIMITE_LOGIN_POR_MINUTO:-10}"
fallos=0

ok()    { echo "  [OK]    $*"; }
falla() { echo "  [FALLA] $*"; fallos=$((fallos + 1)); }

# -k: con DOMINIO=localhost el certificado lo emite la CA local de Caddy.
pedir() { curl -sk --max-time 10 "$@"; }

echo "Verificando $APP"

# Caddy puede tardar unos segundos en emitir el certificado local.
if pedir --retry 10 --retry-all-errors --retry-delay 3 -o /dev/null "$APP/actuator/health"; then
    ok "Caddy responde por HTTPS"
else
    falla "Caddy no responde por HTTPS"; exit 1
fi

salud=$(pedir "$APP/actuator/health")
[[ "$salud" == *'"status":"UP"'* ]] && ok "actuator/health: $salud" || falla "actuator/health: $salud"

codigo=$(pedir -o /dev/null -w '%{http_code} %{redirect_url}' "$HTTP_BASE/mentenova/login")
[[ "$codigo" == 308\ https://* ]] && ok "HTTP redirige a HTTPS ($codigo)" || falla "HTTP no redirige a HTTPS ($codigo)"

cabeceras=$(pedir -D - -o /dev/null "$APP/login")
grep -qi '^set-cookie:.*; *secure' <<<"$cabeceras" && ok "Cookie de sesión con Secure" || falla "La cookie de sesión no tiene Secure"
grep -qi '^strict-transport-security:' <<<"$cabeceras" && ok "Cabecera HSTS presente" || falla "Falta la cabecera HSTS"
grep -qi '^server:' <<<"$cabeceras" && falla "Se expone la cabecera Server" || ok "Sin cabecera Server"

if curl -s --max-time 3 -o /dev/null "http://localhost:8080/mentenova/login"; then
    falla "La aplicación responde en el puerto 8080 sin pasar por Caddy"
else
    ok "El puerto 8080 no está publicado"
fi

# Límite por IP: superar el máximo de POST a /authenticate debe devolver 429.
ultimo=""
for _ in $(seq 1 $((LIMITE_POR_MINUTO + 2))); do
    ultimo=$(pedir -o /dev/null -w '%{http_code}' -X POST "$APP/authenticate" -d 'correo=humo@ci.local&password=x')
done
[[ "$ultimo" == 429 ]] && ok "Límite de login por IP activo (429)" || falla "Límite de login por IP no respondió 429 (último: $ultimo)"

if (( fallos > 0 )); then
    echo "Verificación con $fallos fallo(s)."; exit 1
fi
echo "Despliegue verificado."
