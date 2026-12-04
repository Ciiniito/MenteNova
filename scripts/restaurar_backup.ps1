<#
.SYNOPSIS
    Prueba de restauracion: carga un backup de MenteNova en una base de prueba y la verifica.

.DESCRIPTION
    1. Toma el archivo indicado, o con -Ultimo el backup mas reciente de -Carpeta.
    2. Borra y vuelve a crear la base destino (por defecto mentenova_restore_test), con dueno -Dueno.
    3. Restaura con pg_restore --no-owner --role=<Dueno> --exit-on-error.
    4. Verifica: las 15 tablas del APF2, conteo de filas (usuario, paciente, cita, pago, auditoria),
       triggers trg_cita_anti_solapamiento y trg_auditoria_cita, y que las tablas sean del dueno.
    5. Con -Eliminar borra la base de prueba al final (solo si todas las verificaciones pasan).

    Nunca toca la base de produccion (mentenova) salvo que se agregue -Forzar de forma explicita.
    Las bases del sistema (postgres, template0, template1) nunca se aceptan como destino.

    Clave del administrador: -ClaveAdmin, la variable PGPASSWORD o el archivo pgpass
    (%APPDATA%\postgresql\pgpass.conf). Si no hay ninguna, se pide por teclado. Nunca se muestra.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File scripts\restaurar_backup.ps1 -Ultimo -Eliminar

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File scripts\restaurar_backup.ps1 C:\MenteNova\backups\mentenova_20261204_020000.dump
#>
[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [string]$Archivo,
    [switch]$Ultimo,
    [string]$Carpeta = 'C:\MenteNova\backups',
    [string]$BaseOrigen = 'mentenova',
    [string]$BaseDestino = 'mentenova_restore_test',
    [string]$Servidor = 'localhost',
    [int]$Puerto = 5432,
    [string]$UsuarioAdmin = 'postgres',
    [string]$ClaveAdmin,
    [string]$Dueno = 'mentenova_app',
    [switch]$Forzar,
    [switch]$Eliminar
)

$ErrorActionPreference = 'Stop'

$BaseProduccion = 'mentenova'
$BasesSistema = @('postgres', 'template0', 'template1')
$TablasApf2 = @(
    'rol', 'usuario', 'paciente', 'psicologo', 'especialidad', 'psicologo_especialidad',
    'disponibilidad', 'excepcion_disponibilidad', 'estado_cita', 'cita', 'historial_cita',
    'atencion', 'pago', 'notificacion', 'auditoria'
)
$TablasConteo = @('usuario', 'paciente', 'cita', 'pago', 'auditoria')
$TriggersEsperados = @('trg_cita_anti_solapamiento', 'trg_auditoria_cita')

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

# Quita tildes y simbolos de los mensajes de PostgreSQL (en espanol) para cualquier consola.
function ConvertTo-Ascii([string]$Texto) {
    $sinTildes = -join ($Texto.Normalize([Text.NormalizationForm]::FormD).ToCharArray() |
        Where-Object { [Globalization.CharUnicodeInfo]::GetUnicodeCategory($_) -ne 'NonSpacingMark' })
    return (($sinTildes -replace '[\u00AB\u00BB]', '"') -replace '[\u00A1\u00BF]', '') -replace '[^\x20-\x7E]', '?'
}

# Ejecuta psql / pg_restore como administrador. Si hay clave, PGPASSWORD solo existe mientras corre
# el programa. En Windows estas herramientas escriben sus mensajes en ANSI (1252).
function Invoke-Herramienta {
    param([string]$Exe, [string[]]$Argumentos)
    $ErrorActionPreference = 'Continue'
    $claveAnterior = $env:PGPASSWORD
    $codificacionAnterior = [Console]::OutputEncoding
    if ($ClaveAdmin) { $env:PGPASSWORD = $ClaveAdmin }
    try {
        try { [Console]::OutputEncoding = [System.Text.Encoding]::Default } catch { }
        $salida = @(& $Exe @Argumentos 2>&1 | ForEach-Object { ConvertTo-Ascii "$_" })
        $codigo = $LASTEXITCODE
    }
    finally {
        try { [Console]::OutputEncoding = $codificacionAnterior } catch { }
        if ($ClaveAdmin) {
            if ($null -ne $claveAnterior) { $env:PGPASSWORD = $claveAnterior }
            else { Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue }
        }
    }
    if ($codigo -ne 0) {
        $lineas = @($salida | Where-Object { $_.Trim() })
        foreach ($linea in $lineas) { Write-Info $linea }
        $mensaje = "$(Split-Path $Exe -Leaf) termino con codigo $codigo"
        if ($lineas.Count -gt 0) { $mensaje += ": $($lineas[0].Trim())" }
        throw $mensaje
    }
    return [pscustomobject]@{ Codigo = $codigo; Salida = $salida }
}

function Invoke-Psql([string]$Base, [string[]]$Argumentos) {
    Invoke-Herramienta $script:Psql (@('-h', $Servidor, '-p', "$Puerto", '-U', $UsuarioAdmin, '-d', $Base,
            '-w', '-X', '-q', '-v', 'ON_ERROR_STOP=1') + $Argumentos)
}

function Get-Filas([string]$Base, [string]$Sql) {
    @((Invoke-Psql $Base @('-At', '-c', $Sql)).Salida | Where-Object { $_ })
}

function Get-Valor([string]$Base, [string]$Sql) {
    Get-Filas $Base $Sql | Select-Object -First 1
}

try {
    $identificador = '^[a-z_][a-z0-9_]*$'
    foreach ($par in @(@('BaseDestino', $BaseDestino), @('Dueno', $Dueno), @('UsuarioAdmin', $UsuarioAdmin))) {
        if ($par[1] -notmatch $identificador) { throw "Valor no valido para -$($par[0]): $($par[1]) (usa minusculas, numeros y _)." }
    }
    if ($BaseOrigen -notmatch '^[A-Za-z0-9_-]+$') { throw "Valor no valido para -BaseOrigen: $BaseOrigen" }

    # Proteccion de la base de produccion: esta prueba BORRA la base destino.
    if ($BasesSistema -contains $BaseDestino) {
        throw "No se puede restaurar sobre la base del sistema '$BaseDestino'."
    }
    $protegidas = @($BaseProduccion, $BaseOrigen.ToLowerInvariant()) | Select-Object -Unique
    $esProduccion = $protegidas -contains $BaseDestino
    if ($esProduccion -and -not $Forzar) {
        throw "La base destino '$BaseDestino' es la base de produccion y esta prueba la BORRARIA. Usa otra base (por defecto mentenova_restore_test) o agrega -Forzar si de verdad quieres reemplazarla."
    }
    if ($esProduccion -and $Eliminar) {
        throw 'No se puede usar -Eliminar cuando el destino es la base de produccion.'
    }
    if ($Archivo -and $Ultimo) { throw 'Indica un archivo o -Ultimo, no ambos.' }
    if (-not $Archivo -and -not $Ultimo) { throw 'Indica el archivo .dump a restaurar o usa -Ultimo para tomar el mas reciente.' }

    Write-Host 'MenteNova - prueba de restauracion de backup' -ForegroundColor White
    if ($esProduccion) {
        Write-Aviso "-Forzar: se va a BORRAR y reemplazar la base de produccion '$BaseDestino'."
    }

    Write-Paso '1/5 Archivo de backup'
    $script:Psql = Find-Binario 'psql'
    $pgRestore = Join-Path (Split-Path $script:Psql) 'pg_restore.exe'
    if (-not (Test-Path -LiteralPath $pgRestore)) { $pgRestore = Find-Binario 'pg_restore' }

    if ($Ultimo) {
        if (-not (Test-Path -LiteralPath $Carpeta -PathType Container)) { throw "No existe la carpeta de backups: $Carpeta" }
        $patron = '^' + [regex]::Escape($BaseOrigen) + '_\d{8}_\d{6}\.dump$'
        $reciente = Get-ChildItem -LiteralPath $Carpeta -Filter "${BaseOrigen}_*.dump" -File |
            Where-Object { $_.Name -match $patron } | Sort-Object Name -Descending | Select-Object -First 1
        if (-not $reciente) { throw "No hay backups ${BaseOrigen}_YYYYMMDD_HHmmss.dump en $Carpeta" }
        $Archivo = $reciente.FullName
    }
    if (-not (Test-Path -LiteralPath $Archivo -PathType Leaf)) { throw "No existe el archivo: $Archivo" }
    $Archivo = (Resolve-Path -LiteralPath $Archivo).ProviderPath
    $info = Get-Item -LiteralPath $Archivo
    if ($info.Length -eq 0) { throw "El archivo esta vacio: $Archivo" }
    $lista = Invoke-Herramienta $pgRestore @('--list', $Archivo)
    $entradas = @($lista.Salida | Where-Object { $_.Trim() -and -not $_.StartsWith(';') })
    if ($entradas.Count -eq 0) { throw 'El backup no contiene objetos (pg_restore --list no lista nada).' }
    Write-Ok "$($info.Name) ($([math]::Round($info.Length / 1KB, 1)) KB, $($entradas.Count) objetos)"

    if (-not $ClaveAdmin -and -not $env:PGPASSWORD) {
        $pgpass = if ($env:PGPASSFILE) { $env:PGPASSFILE } else { Join-Path $env:APPDATA 'postgresql\pgpass.conf' }
        if (-not (Test-Path -LiteralPath $pgpass)) {
            $segura = Read-Host -AsSecureString "Clave del usuario $UsuarioAdmin"
            $ClaveAdmin = [Runtime.InteropServices.Marshal]::PtrToStringAuto(
                [Runtime.InteropServices.Marshal]::SecureStringToBSTR($segura))
        }
    }

    Write-Paso '2/5 Conexion con el servidor'
    $version = Get-Valor 'postgres' 'SHOW server_version'
    Write-Ok "PostgreSQL $version en ${Servidor}:$Puerto (usuario $UsuarioAdmin)"
    if ((Get-Valor 'postgres' "SELECT count(*) FROM pg_roles WHERE rolname = '$Dueno'") -eq '0') {
        throw "No existe el rol $Dueno. Ejecuta primero database\actualizar_base_local.ps1 o crea el rol."
    }
    Write-Ok "El rol $Dueno existe."

    Write-Paso "3/5 Recrear la base $BaseDestino"
    Invoke-Psql 'postgres' @('-c', "DROP DATABASE IF EXISTS $BaseDestino WITH (FORCE)") | Out-Null
    Invoke-Psql 'postgres' @('-c', "CREATE DATABASE $BaseDestino OWNER $Dueno TEMPLATE template0") | Out-Null
    Write-Ok "Base $BaseDestino creada (dueno: $Dueno)."

    Write-Paso '4/5 pg_restore'
    $cronometro = [Diagnostics.Stopwatch]::StartNew()
    Invoke-Herramienta $pgRestore @('-h', $Servidor, '-p', "$Puerto", '-U', $UsuarioAdmin, '-d', $BaseDestino, '-w',
        '--no-owner', "--role=$Dueno", '--exit-on-error', $Archivo) | Out-Null
    $cronometro.Stop()
    Write-Ok "Restauracion completa en $([math]::Round($cronometro.Elapsed.TotalSeconds, 1)) s."

    Write-Paso '5/5 Verificaciones'
    $problemas = New-Object System.Collections.Generic.List[string]

    $listaTablas = ($TablasApf2 | ForEach-Object { "'$_'" }) -join ', '
    $existentes = Get-Filas $BaseDestino "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public' AND table_type = 'BASE TABLE' AND table_name IN ($listaTablas)"
    $faltan = @($TablasApf2 | Where-Object { $existentes -notcontains $_ })
    if ($faltan.Count -eq 0) { Write-Ok "Las $($TablasApf2.Count) tablas del APF2 existen." }
    else { $problemas.Add("Faltan tablas: $($faltan -join ', ')") }

    $conteo = $TablasConteo | Where-Object { $existentes -contains $_ } |
        ForEach-Object { "SELECT '$_', count(*) FROM $_" }
    $total = 0
    if ($conteo) {
        foreach ($fila in (Get-Filas $BaseDestino ($conteo -join ' UNION ALL '))) {
            $tabla, $filas = $fila -split '\|'
            $total += [int]$filas
            Write-Info ('{0,-10} {1,8} filas' -f $tabla, $filas)
        }
    }
    if ($total -eq 0) { Write-Aviso 'Las tablas principales estan vacias. Revisa si el backup era de una base sin datos.' }

    $listaTriggers = ($TriggersEsperados | ForEach-Object { "'$_'" }) -join ', '
    $triggers = Get-Filas $BaseDestino "SELECT tgname FROM pg_trigger WHERE NOT tgisinternal AND tgname IN ($listaTriggers)"
    $faltanTriggers = @($TriggersEsperados | Where-Object { $triggers -notcontains $_ })
    if ($faltanTriggers.Count -eq 0) { Write-Ok "Triggers presentes: $($TriggersEsperados -join ', ')." }
    else { $problemas.Add("Faltan triggers: $($faltanTriggers -join ', ')") }

    $ajenas = Get-Filas $BaseDestino "SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tableowner <> '$Dueno'"
    if ($ajenas.Count -eq 0) { Write-Ok "Todas las tablas pertenecen a $Dueno." }
    else { $problemas.Add("Tablas con otro dueno: $($ajenas -join ', ')") }

    if ($problemas.Count -gt 0) {
        foreach ($problema in $problemas) { Write-Host "    [FALLA] $problema" -ForegroundColor Red }
        throw "La verificacion encontro $($problemas.Count) problema(s). La base $BaseDestino se conserva para revisarla."
    }

    if ($Eliminar) {
        Write-Paso "Eliminar la base de prueba $BaseDestino"
        Invoke-Psql 'postgres' @('-c', "DROP DATABASE $BaseDestino WITH (FORCE)") | Out-Null
        Write-Ok "Base $BaseDestino eliminada."
    }
    else {
        Write-Info "La base $BaseDestino queda disponible. Usa -Eliminar para borrarla al terminar."
    }

    Write-Host ''
    Write-Host "Listo: el backup $($info.Name) se restaura correctamente." -ForegroundColor Green
    exit 0
}
catch {
    Write-Host ''
    Write-Host "ERROR: $($_.Exception.Message)" -ForegroundColor Red
    exit 1
}
