<#
.SYNOPSIS
    Registra (o elimina) la tarea programada diaria que ejecuta backup_postgres.ps1.

.DESCRIPTION
    Crea la tarea "MenteNova - Backup PostgreSQL" en el Programador de tareas de Windows. Corre
    todos los dias a la hora indicada (por defecto 02:00) con:
        powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts\backup_postgres.ps1 ...
    Si el equipo estaba apagado a esa hora, la tarea se ejecuta apenas vuelva a estar disponible.
    Si el backup falla, el script termina con codigo 1 y el Programador de tareas lo muestra en
    "Resultado de la ultima ejecucion" (0x1). El detalle queda en <Carpeta>\backup.log.

    CLAVE: este script no acepta clave a proposito. Lo que se pone en los argumentos de la tarea
    se puede ver en el Programador de tareas y en la lista de procesos. Crea en su lugar un archivo
    pgpass para el usuario de Windows que ejecuta la tarea:
        %APPDATA%\postgresql\pgpass.conf
    con una linea por conexion (servidor:puerto:base:usuario:clave), por ejemplo:
        localhost:5432:mentenova:mentenova_app:TU_CLAVE
    pg_dump lo lee solo. Si la tarea corre como SYSTEM, el archivo va en
    C:\Windows\System32\config\systemprofile\AppData\Roaming\postgresql\pgpass.conf.

    -SoloMostrar muestra lo que se registraria (accion, disparador, usuario) sin tocar nada.
    -Eliminar quita la tarea.
    -SinSesion ejecuta la tarea aunque no hayas iniciado sesion (tipo S4U, sin guardar tu clave
    de Windows). Puede requerir abrir PowerShell como administrador.

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File scripts\programar_backup_windows.ps1 -SoloMostrar

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File scripts\programar_backup_windows.ps1 -Hora 03:30 -RetencionDias 30

.EXAMPLE
    powershell -NoProfile -ExecutionPolicy Bypass -File scripts\programar_backup_windows.ps1 -Eliminar
#>
[CmdletBinding()]
param(
    [string]$Hora = '02:00',
    [string]$NombreTarea = 'MenteNova - Backup PostgreSQL',
    [string]$Servidor = 'localhost',
    [int]$Puerto = 5432,
    [string]$BaseDatos = 'mentenova',
    [string]$Usuario = 'mentenova_app',
    [string]$Carpeta = 'C:\MenteNova\backups',
    [int]$RetencionDias = 14,
    [switch]$SinSesion,
    [switch]$SoloMostrar,
    [switch]$Eliminar
)

$ErrorActionPreference = 'Stop'

function Write-Paso([string]$Texto) { Write-Host ''; Write-Host "==> $Texto" -ForegroundColor Cyan }
function Write-Ok([string]$Texto) { Write-Host "    [OK] $Texto" -ForegroundColor Green }
function Write-Info([string]$Texto) { Write-Host "    $Texto" }
function Write-Aviso([string]$Texto) { Write-Host "    [AVISO] $Texto" -ForegroundColor Yellow }

# Pone comillas a un argumento para la linea de comandos de powershell.exe.
function Format-Argumento([string]$Valor) {
    if ($Valor -match '[\s"]') { return '"' + $Valor.Replace('"', '\"') + '"' }
    return $Valor
}

try {
    Write-Host 'MenteNova - tarea programada de backup' -ForegroundColor White
    $existente = Get-ScheduledTask -TaskName $NombreTarea -ErrorAction SilentlyContinue

    if ($Eliminar) {
        Write-Paso "Eliminar la tarea '$NombreTarea'"
        if (-not $existente) {
            Write-Info 'La tarea no existe; no hay nada que eliminar.'
        }
        elseif ($SoloMostrar) {
            Write-Info "Se eliminaria la tarea '$NombreTarea' (ruta $($existente.TaskPath))."
            Write-Info 'No se modifico nada (-SoloMostrar).'
        }
        else {
            Unregister-ScheduledTask -TaskName $NombreTarea -Confirm:$false
            Write-Ok 'Tarea eliminada.'
        }
        exit 0
    }

    Write-Paso '1/3 Datos de la tarea'
    $horaInicio = [datetime]::MinValue
    if (-not [datetime]::TryParseExact($Hora, [string[]]@('HH:mm', 'H:mm'), [Globalization.CultureInfo]::InvariantCulture,
            [Globalization.DateTimeStyles]::None, [ref]$horaInicio)) {
        throw "Hora no valida: $Hora (usa el formato HH:mm, por ejemplo 02:00)."
    }
    if ($RetencionDias -lt 0) { throw 'RetencionDias no puede ser negativo.' }

    $scriptBackup = Join-Path $PSScriptRoot 'backup_postgres.ps1'
    if (-not (Test-Path -LiteralPath $scriptBackup)) { throw "No se encontro $scriptBackup" }
    $Carpeta = $Carpeta.TrimEnd('\')  # una barra final antes de la comilla rompe el argumento

    $argumentos = @(
        '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Format-Argumento $scriptBackup),
        '-Servidor', (Format-Argumento $Servidor), '-Puerto', $Puerto,
        '-BaseDatos', (Format-Argumento $BaseDatos), '-Usuario', (Format-Argumento $Usuario),
        '-Carpeta', (Format-Argumento $Carpeta), '-RetencionDias', $RetencionDias
    ) -join ' '
    $powershell = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
    $usuarioWindows = [Security.Principal.WindowsIdentity]::GetCurrent().Name
    $tipoInicio = if ($SinSesion) { 'S4U' } else { 'Interactive' }

    $accion = New-ScheduledTaskAction -Execute $powershell -Argument $argumentos -WorkingDirectory $PSScriptRoot
    $disparador = New-ScheduledTaskTrigger -Daily -At $horaInicio
    $principal = New-ScheduledTaskPrincipal -UserId $usuarioWindows -LogonType $tipoInicio -RunLevel Limited
    $opciones = New-ScheduledTaskSettingsSet -StartWhenAvailable -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries `
        -ExecutionTimeLimit (New-TimeSpan -Hours 2) -MultipleInstances IgnoreNew

    Write-Info "Tarea:       $NombreTarea"
    Write-Info "Programa:    $powershell"
    Write-Info "Argumentos:  $argumentos"
    Write-Info "Directorio:  $PSScriptRoot"
    Write-Info "Disparador:  diario a las $($horaInicio.ToString('HH:mm')) (si el equipo estaba apagado, al encenderlo)"
    Write-Info "Usuario:     $usuarioWindows ($(if ($SinSesion) { 'aunque no haya sesion iniciada, S4U' } else { 'solo con la sesion iniciada' }))"
    Write-Info 'Opciones:    limite de 2 horas, no se superponen ejecuciones, funciona con bateria'

    Write-Paso '2/3 Clave de PostgreSQL'
    $pgpass = if ($env:PGPASSFILE) { $env:PGPASSFILE } else { Join-Path $env:APPDATA 'postgresql\pgpass.conf' }
    if (Test-Path -LiteralPath $pgpass) {
        Write-Ok "Se usara el archivo pgpass: $pgpass"
    }
    else {
        Write-Aviso "No existe $pgpass. Sin el, pg_dump no tendra clave y cada backup fallara."
        Write-Aviso "Crealo con una linea: ${Servidor}:${Puerto}:${BaseDatos}:${Usuario}:TU_CLAVE (ver scripts\README.md)."
    }

    Write-Paso '3/3 Registro en el Programador de tareas'
    if ($SoloMostrar) {
        if ($existente) { Write-Info "La tarea ya existe; se reemplazaria." }
        Write-Info 'No se registro nada (-SoloMostrar).'
        exit 0
    }
    Register-ScheduledTask -TaskName $NombreTarea -Action $accion -Trigger $disparador -Principal $principal `
        -Settings $opciones -Description 'Backup diario de la base PostgreSQL de MenteNova (scripts\backup_postgres.ps1).' `
        -Force | Out-Null
    if ($existente) { Write-Ok 'Tarea actualizada.' } else { Write-Ok 'Tarea registrada.' }
    Write-Info "Para probarla ahora: Start-ScheduledTask -TaskName '$NombreTarea'"
    Write-Info "Resultado: revisa $Carpeta\backup.log o el Programador de tareas (taskschd.msc)."
    exit 0
}
catch {
    Write-Host ''
    Write-Host "ERROR: $($_.Exception.Message)" -ForegroundColor Red
    exit 1
}
