<#
.SYNOPSIS
    Copia de seguridad de la base PostgreSQL de MenteNova (pg_dump -Fc) con verificacion y retencion.

.DESCRIPTION
    1. Genera <Carpeta>\<BaseDatos>_YYYYMMDD_HHmmss.dump con pg_dump en formato custom (-Fc).
       Primero escribe un archivo .tmp y solo lo renombra a .dump si todo salio bien, asi una
       ejecucion fallida nunca deja un .dump truncado.
    2. Verifica el archivo con pg_restore --list (falla si esta vacio o si no se puede leer).
    3. Borra los backups <BaseDatos>_YYYYMMDD_HHmmss.dump con mas de -RetencionDias dias.
       Solo se ejecuta si el backup nuevo es valido. -RetencionDias 0 desactiva la limpieza.
    4. Agrega una linea de resumen a <Carpeta>\backup.log en cada ejecucion (OK o ERROR).
    Codigo de salida: 0 si todo salio bien, 1 si algo fallo (el Programador de tareas lo marca).

    Clave: usa -Clave, o la variable de entorno PGPASSWORD, o el archivo pgpass
    (%APPDATA%\postgresql\pgpass.conf). Para tareas programadas usa pgpass: lo que se escribe en
    la linea de comandos queda visible en el Programador de tareas y en la lista de procesos.
    La clave nunca se muestra ni se escribe en el log.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File scripts\backup_postgres.ps1

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File scripts\backup_postgres.ps1 -Carpeta D:\backups -RetencionDias 30
#>
[CmdletBinding()]
param(
    [string]$Servidor = 'localhost',
    [int]$Puerto = 5432,
    [string]$BaseDatos = 'mentenova',
    [string]$Usuario = 'mentenova_app',
    [string]$Clave,
    [string]$Carpeta = 'C:\MenteNova\backups',
    [int]$RetencionDias = 14
)

$ErrorActionPreference = 'Stop'
$Cultura = [Globalization.CultureInfo]::InvariantCulture

function Write-Paso([string]$Texto) { Write-Host ''; Write-Host "==> $Texto" -ForegroundColor Cyan }
function Write-Ok([string]$Texto) { Write-Host "    [OK] $Texto" -ForegroundColor Green }
function Write-Info([string]$Texto) { Write-Host "    $Texto" }
function Write-Aviso([string]$Texto) { Write-Host "    [AVISO] $Texto" -ForegroundColor Yellow }

function Find-Binario([string]$Nombre) {
    $enPath = Get-Command "$Nombre.exe" -ErrorAction SilentlyContinue
    if ($enPath) { return $enPath.Source }
    $instalados = @(Get-ChildItem "C:\Program Files\PostgreSQL\*\bin\$Nombre.exe" -ErrorAction SilentlyContinue |
        Sort-Object { [int]($_.Directory.Parent.Name -replace '[^0-9]', '') } -Descending)
    if ($instalados.Count -gt 0) { return $instalados[0].FullName }
    throw "No se encontro $Nombre.exe. Instala PostgreSQL 15 o superior o agrega su carpeta bin al PATH."
}

# Quita tildes y simbolos para que los mensajes de PostgreSQL (en espanol) se lean bien en
# cualquier consola y el log quede en ASCII.
function ConvertTo-Ascii([string]$Texto) {
    $sinTildes = -join ($Texto.Normalize([Text.NormalizationForm]::FormD).ToCharArray() |
        Where-Object { [Globalization.CharUnicodeInfo]::GetUnicodeCategory($_) -ne 'NonSpacingMark' })
    return (($sinTildes -replace '[\u00AB\u00BB]', '"') -replace '[\u00A1\u00BF]', '') -replace '[^\x20-\x7E]', '?'
}

# Ejecuta pg_dump / pg_restore y devuelve el codigo de salida y lo que escribio (stdout + stderr).
# Si se paso -Clave, PGPASSWORD solo existe mientras corre el programa y luego se restaura.
# En Windows estas herramientas escriben sus mensajes en la pagina de codigos ANSI (1252), por eso
# la salida se decodifica con [Text.Encoding]::Default solo durante la llamada.
function Invoke-Herramienta {
    param([string]$Exe, [string[]]$Argumentos)
    $ErrorActionPreference = 'Continue'
    $claveAnterior = $env:PGPASSWORD
    $codificacionAnterior = [Console]::OutputEncoding
    if ($Clave) { $env:PGPASSWORD = $Clave }
    try {
        try { [Console]::OutputEncoding = [System.Text.Encoding]::Default } catch { }
        $salida = @(& $Exe @Argumentos 2>&1 | ForEach-Object { ConvertTo-Ascii "$_" })
        return [pscustomobject]@{ Codigo = $LASTEXITCODE; Salida = $salida }
    }
    finally {
        try { [Console]::OutputEncoding = $codificacionAnterior } catch { }
        if ($Clave) {
            if ($null -ne $claveAnterior) { $env:PGPASSWORD = $claveAnterior }
            else { Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue }
        }
    }
}

function Get-MensajeHerramienta([string]$Programa, $Resultado) {
    $lineas = @($Resultado.Salida | Where-Object { $_ -and $_.Trim() })
    foreach ($linea in $lineas) { Write-Info $linea }
    $mensaje = "$Programa termino con codigo $($Resultado.Codigo)"
    if ($lineas.Count -gt 0) { $mensaje += ": $($lineas[0].Trim())" }
    if (($lineas -join ' ') -match 'password|contrase') {
        $mensaje += ' (configura la clave con -Clave, PGPASSWORD o %APPDATA%\postgresql\pgpass.conf)'
    }
    return $mensaje
}

function Format-Tamano([long]$Bytes) {
    if ($Bytes -ge 1MB) { return ($Bytes / 1MB).ToString('0.00', $Cultura) + ' MB' }
    return ($Bytes / 1KB).ToString('0.0', $Cultura) + ' KB'
}

$cronometro = [Diagnostics.Stopwatch]::StartNew()
$codigoSalida = 1
$archivoLog = $null
$temporal = $null
$archivoGuardado = '-'
$tamano = '-'
$eliminados = 0
$detalle = ''

try {
    if ($BaseDatos -notmatch '^[A-Za-z0-9_-]+$') { throw "Nombre de base no valido: $BaseDatos (usa letras, numeros, guion y _)." }
    if ($RetencionDias -lt 0) { throw 'RetencionDias no puede ser negativo (0 desactiva la limpieza).' }

    Write-Host 'MenteNova - copia de seguridad de PostgreSQL' -ForegroundColor White

    Write-Paso '1/4 Herramientas y carpeta de destino'
    $pgDump = Find-Binario 'pg_dump'
    $pgRestore = Join-Path (Split-Path $pgDump) 'pg_restore.exe'
    if (-not (Test-Path -LiteralPath $pgRestore)) { $pgRestore = Find-Binario 'pg_restore' }
    Write-Info "pg_dump: $pgDump"

    if (-not (Test-Path -LiteralPath $Carpeta -PathType Container)) {
        New-Item -ItemType Directory -Path $Carpeta -Force | Out-Null
        Write-Ok "Carpeta creada: $Carpeta"
    }
    $Carpeta = (Resolve-Path -LiteralPath $Carpeta).ProviderPath
    $archivoLog = Join-Path $Carpeta 'backup.log'
    Write-Info "Servidor: ${Servidor}:$Puerto | Base: $BaseDatos | Usuario: $Usuario"
    Write-Info "Carpeta: $Carpeta | Retencion: $RetencionDias dias"

    $nombreArchivo = '{0}_{1}.dump' -f $BaseDatos, (Get-Date -Format 'yyyyMMdd_HHmmss')
    $archivoFinal = Join-Path $Carpeta $nombreArchivo
    if (Test-Path -LiteralPath $archivoFinal) { throw "Ya existe $nombreArchivo; vuelve a intentarlo en unos segundos." }
    $temporal = "$archivoFinal.tmp"

    Write-Paso "2/4 pg_dump de $BaseDatos"
    $dump = Invoke-Herramienta $pgDump @('-h', $Servidor, '-p', "$Puerto", '-U', $Usuario, '-d', $BaseDatos,
        '-w', '-Fc', '-f', $temporal)
    if ($dump.Codigo -ne 0) { throw (Get-MensajeHerramienta 'pg_dump' $dump) }
    $bytes = (Get-Item -LiteralPath $temporal).Length
    if ($bytes -eq 0) { throw 'pg_dump genero un archivo vacio.' }
    Write-Ok "Volcado generado ($(Format-Tamano $bytes))."

    Write-Paso '3/4 Verificacion con pg_restore --list'
    $lista = Invoke-Herramienta $pgRestore @('--list', $temporal)
    if ($lista.Codigo -ne 0) { throw (Get-MensajeHerramienta 'pg_restore --list' $lista) }
    $entradas = @($lista.Salida | Where-Object { $_.Trim() -and -not $_.StartsWith(';') })
    if ($entradas.Count -eq 0) { throw 'El backup no contiene objetos (pg_restore --list no lista nada).' }
    $tablasConDatos = @($entradas | Where-Object { $_ -match ' TABLE DATA ' }).Count
    Write-Ok "$($entradas.Count) objetos en el indice, $tablasConDatos tablas con datos."

    Move-Item -LiteralPath $temporal -Destination $archivoFinal
    $temporal = $null
    $archivoGuardado = $nombreArchivo
    $tamano = Format-Tamano $bytes
    Write-Ok "Backup guardado: $archivoFinal"

    Write-Paso '4/4 Retencion'
    if ($RetencionDias -eq 0) {
        Write-Info 'Limpieza desactivada (-RetencionDias 0).'
    }
    else {
        $limite = (Get-Date).AddDays(-$RetencionDias)
        $patron = '^' + [regex]::Escape($BaseDatos) + '_\d{8}_\d{6}\.dump$'
        $viejos = @(Get-ChildItem -LiteralPath $Carpeta -Filter "${BaseDatos}_*.dump" -File |
            Where-Object { $_.Name -match $patron -and $_.LastWriteTime -lt $limite -and $_.FullName -ne $archivoFinal } |
            Sort-Object Name)
        foreach ($viejo in $viejos) {
            Remove-Item -LiteralPath $viejo.FullName -Force
            $eliminados++
            Write-Info "Eliminado: $($viejo.Name) ($($viejo.LastWriteTime.ToString('yyyy-MM-dd HH:mm', $Cultura)))"
        }
        Write-Ok "$eliminados backups con mas de $RetencionDias dias eliminados."
    }

    $codigoSalida = 0
}
catch {
    $detalle = $_.Exception.Message
    Write-Host ''
    Write-Host "ERROR: $detalle" -ForegroundColor Red
}

if ($temporal -and (Test-Path -LiteralPath $temporal)) {
    Remove-Item -LiteralPath $temporal -Force -ErrorAction SilentlyContinue
}

$cronometro.Stop()
$duracion = $cronometro.Elapsed.TotalSeconds.ToString('0.0', $Cultura) + ' s'
$resultado = if ($codigoSalida -eq 0) { 'OK' } else { 'ERROR' }
$lineaLog = '{0} | {1} | {2} | {3} | {4} | eliminados: {5}' -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'),
    $resultado, $archivoGuardado, $tamano, $duracion, $eliminados
if ($detalle) { $lineaLog += ' | ' + ($detalle -replace '[\r\n|]+', ' ') }

if ($archivoLog) {
    try {
        [System.IO.File]::AppendAllText($archivoLog, $lineaLog + [Environment]::NewLine, (New-Object System.Text.UTF8Encoding($false)))
    }
    catch {
        Write-Aviso "No se pudo escribir en $archivoLog : $($_.Exception.Message)"
    }
}
else {
    Write-Aviso 'No se escribio el log porque la carpeta de destino no esta disponible.'
}

if ($codigoSalida -eq 0) {
    Write-Host ''
    Write-Host "Listo: $archivoGuardado ($tamano) en $duracion." -ForegroundColor Green
}
exit $codigoSalida
