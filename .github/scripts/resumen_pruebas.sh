#!/usr/bin/env sh
# Resume en Markdown los resultados de "mvnw verify -Pintegracion": pruebas (surefire y
# failsafe) y cobertura de JaCoCo. En CI la salida va a $GITHUB_STEP_SUMMARY.
# Uso: sh .github/scripts/resumen_pruebas.sh [carpeta target]
set -eu

TARGET="${1:-target}"

# Suma los atributos tests/failures/errors/skipped de los TEST-*.xml de una carpeta.
contar() {
    carpeta="$1"
    if ! ls "$carpeta"/TEST-*.xml >/dev/null 2>&1; then
        echo "| $2 | sin resultados | | | |"
        return
    fi
    cat "$carpeta"/TEST-*.xml | grep -o '<testsuite [^>]*>' | awk -v nombre="$2" '
        function attr(n,   r) { if (match($0, n "=\"[0-9]+\"")) { r = substr($0, RSTART, RLENGTH); gsub(/[^0-9]/, "", r); return r + 0 } return 0 }
        { t += attr("tests"); f += attr("failures"); e += attr("errors"); s += attr("skipped") }
        END { printf "| %s | %d | %d | %d | %d |\n", nombre, t, t - f - e - s, f + e, s }'
}

echo "## Resultados de las pruebas"
echo
echo "| Tipo | Total | Aprobadas | Fallidas | Omitidas |"
echo "|---|---:|---:|---:|---:|"
contar "$TARGET/surefire-reports" "Unitarias"
contar "$TARGET/failsafe-reports" "Integración (PostgreSQL)"
echo

CSV="$TARGET/site/jacoco/jacoco.csv"
if [ -f "$CSV" ]; then
    # Columnas: 4-5 instrucciones, 6-7 ramas, 8-9 líneas (perdidas, cubiertas).
    awk -F, 'NR > 1 { im += $4; ic += $5; bm += $6; bc += $7; lm += $8; lc += $9 }
        function pct(c, m) { return (c + m) ? sprintf("%.1f %%", 100 * c / (c + m)) : "-" }
        END {
            print "## Cobertura (JaCoCo)"
            print ""
            print "| Métrica | Cobertura |"
            print "|---|---:|"
            print "| Líneas | " pct(lc, lm) " |"
            print "| Ramas | " pct(bc, bm) " |"
            print "| Instrucciones | " pct(ic, im) " |"
        }' "$CSV"
else
    echo "_No se generó el reporte de cobertura._"
fi
