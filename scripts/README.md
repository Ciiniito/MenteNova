# Backups de PostgreSQL de MenteNova

Scripts para sacar copias de seguridad de la base `mentenova`, comprobar que se pueden restaurar y
programarlas para que corran solas.

| Script | Para qué |
|---|---|
| `backup_postgres.ps1` | Backup en Windows (`pg_dump -Fc`), verificación, retención y log. |
| `backup_postgres.sh` | Lo mismo en Linux. |
| `restaurar_backup.ps1` / `restaurar_backup.sh` | Prueba de restauración en una base aparte (`mentenova_restore_test`) con verificaciones. |
| `programar_backup_windows.ps1` | Registra la tarea diaria en el Programador de tareas de Windows. |

Los scripts de Windows buscan `pg_dump`, `pg_restore` y `psql` en el `PATH` o en
`C:\Program Files\PostgreSQL\*\bin` (usan la versión más nueva). Ejecútalos desde la raíz del proyecto.

## 1. Clave sin escribirla en la línea de comandos (pgpass)

Los backups programados no pueden pedir la clave. No la pongas en los argumentos de la tarea ni del
cron: queda visible en el Programador de tareas y en la lista de procesos. Usa un archivo **pgpass**,
que `pg_dump`, `pg_restore` y `psql` leen solos. Formato, una línea por conexión:

```
servidor:puerto:base:usuario:clave
```

**Windows**: `%APPDATA%\postgresql\pgpass.conf`, del usuario de Windows que ejecuta el backup.

```powershell
New-Item -ItemType Directory -Force "$env:APPDATA\postgresql" | Out-Null
Add-Content -Encoding ASCII "$env:APPDATA\postgresql\pgpass.conf" 'localhost:5432:mentenova:mentenova_app:TU_CLAVE'
# Para la prueba de restauración (usuario postgres en cualquier base):
Add-Content -Encoding ASCII "$env:APPDATA\postgresql\pgpass.conf" 'localhost:5432:*:postgres:CLAVE_POSTGRES'
# Que solo tu usuario pueda leerlo:
icacls "$env:APPDATA\postgresql\pgpass.conf" /inheritance:r /grant:r "${env:USERNAME}:F"
```

**Linux**: `~/.pgpass`, del usuario que ejecuta el cron. PostgreSQL **ignora el archivo** si otros
usuarios pueden leerlo, así que los permisos deben ser `600`:

```bash
echo 'localhost:5432:mentenova:mentenova_app:TU_CLAVE' >> ~/.pgpass
echo 'localhost:5432:*:postgres:CLAVE_POSTGRES' >> ~/.pgpass   # solo para restaurar
chmod 600 ~/.pgpass
```

Otras opciones: la variable `PGPASSWORD` o, solo en Windows, `-Clave` / `-ClaveAdmin`. Sirven para
pruebas manuales. Los scripts nunca muestran la clave ni la escriben en el log, y corren con `-w`:
si no encuentran clave fallan de inmediato en vez de quedarse esperando.

## 2. Backup manual

**Windows**

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\backup_postgres.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\backup_postgres.ps1 -Carpeta D:\backups -RetencionDias 30
```

| Parámetro | Por defecto |
|---|---|
| `-Servidor`, `-Puerto` | `localhost`, `5432` |
| `-BaseDatos`, `-Usuario` | `mentenova`, `mentenova_app` |
| `-Clave` | opcional: si falta usa `PGPASSWORD` o `pgpass.conf` |
| `-Carpeta` | `C:\MenteNova\backups` (se crea si no existe) |
| `-RetencionDias` | `14` (`0` desactiva la limpieza) |

**Linux**

```bash
./scripts/backup_postgres.sh
BACKUP_DIR=/srv/backups RETENCION_DIAS=30 ./scripts/backup_postgres.sh
```

Variables: `PGHOST` (`localhost`), `PGPORT` (`5432`), `PGDATABASE` (`mentenova`), `PGUSER`
(`mentenova_app`), `BACKUP_DIR` (`/var/backups/mentenova`), `RETENCION_DIAS` (`14`).

**Qué hace cada ejecución**

1. `pg_dump -Fc` a `<base>_YYYYMMDD_HHmmss.dump`. Primero escribe un `.tmp` y solo lo renombra si
   todo salió bien: un backup fallido nunca deja un `.dump` a medias.
2. Verifica el archivo con `pg_restore --list` (falla si está vacío o no se puede leer).
3. Borra solo los archivos `<base>_YYYYMMDD_HHmmss.dump` de esa base con más días que la retención,
   y solo si el backup nuevo es válido. No toca otros archivos de la carpeta.
4. Agrega una línea a `backup.log` en la misma carpeta:

   ```
   2026-12-04 02:00:01 | OK | mentenova_20261204_020000.dump | 85.2 KB | 0.7 s | eliminados: 1
   2026-12-04 02:00:01 | ERROR | - | - | 0.3 s | eliminados: 0 | pg_dump termino con codigo 1: ...
   ```

5. Termina con código `0` si todo salió bien y `1` si algo falló. El Programador de tareas y cron
   usan ese código para marcar el error.

Los backups contienen datos personales de pacientes (el sistema no guarda datos clínicos, RN07). Deja la carpeta accesible solo
para quien administra el sistema (el script de Linux crea los archivos con permisos `600`) y guarda
una copia fuera del servidor.

## 3. Probar que un backup se puede restaurar

Un backup que nunca se restauró no está comprobado. El script carga el backup en una base aparte,
por defecto `mentenova_restore_test`, y la revisa:

- que existan las 15 tablas del APF2;
- cuántas filas tienen `usuario`, `paciente`, `cita`, `pago` y `auditoria`;
- que existan los triggers `trg_cita_anti_solapamiento` y `trg_auditoria_cita`;
- que todas las tablas pertenezcan a `mentenova_app`.

```powershell
# El backup más reciente de C:\MenteNova\backups; borra la base de prueba al terminar
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\restaurar_backup.ps1 -Ultimo -Eliminar
# Un archivo concreto (la base de prueba queda creada para revisarla)
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\restaurar_backup.ps1 C:\MenteNova\backups\mentenova_20261204_020000.dump
```

```bash
./scripts/restaurar_backup.sh --ultimo --eliminar
./scripts/restaurar_backup.sh /var/backups/mentenova/mentenova_20261204_020000.dump
```

| Windows | Linux | Uso |
|---|---|---|
| `-Ultimo` | `--ultimo` | Toma el backup más reciente de la carpeta. |
| `-Carpeta` | `--dir` / `BACKUP_DIR` | Carpeta de backups. |
| `-BaseDestino` | `--destino` | Base de prueba (`mentenova_restore_test`). Se **borra y se vuelve a crear**. |
| `-UsuarioAdmin`, `-ClaveAdmin` | `--usuario-admin`, `PGPASSWORD` / `~/.pgpass` | Superusuario (`postgres`). |
| `-Dueno` | `--dueno` | Rol dueño de la base restaurada (`mentenova_app`). |
| `-Eliminar` | `--eliminar` | Borra la base de prueba al final, solo si todo salió bien. |
| `-Forzar` | `--forzar` | Permite restaurar sobre la base de producción `mentenova` (la reemplaza). |

El script se niega a usar `mentenova` como destino si no agregas `-Forzar` / `--forzar`. Nunca
acepta `postgres`, `template0` ni `template1`. Con `-Forzar` no se puede usar `-Eliminar`.

## 4. Programar el backup

**Windows**: tarea diaria `MenteNova - Backup PostgreSQL`.

```powershell
# Ver lo que se registraría, sin tocar nada
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\programar_backup_windows.ps1 -SoloMostrar
# Registrar (02:00 por defecto) o cambiar la hora
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\programar_backup_windows.ps1 -Hora 03:30
# Quitar la tarea
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\programar_backup_windows.ps1 -Eliminar
```

La tarea corre con tu usuario de Windows, así que usa tu `%APPDATA%\postgresql\pgpass.conf`. Por
defecto solo corre si iniciaste sesión. Con `-SinSesion` corre aunque no la hayas iniciado; puede
pedir PowerShell como administrador. Si el equipo estaba apagado a la hora programada, corre al
encenderlo. Acepta también `-Carpeta`, `-RetencionDias`, `-Servidor`, `-Puerto`, `-BaseDatos` y
`-Usuario`, que se pasan al backup. Para probarla ya:
`Start-ScheduledTask -TaskName 'MenteNova - Backup PostgreSQL'`.

**Linux**: cron del usuario que tiene el `~/.pgpass` (`crontab -e`):

```cron
0 2 * * * BACKUP_DIR=/var/backups/mentenova RETENCION_DIAS=14 /opt/mentenova/scripts/backup_postgres.sh >> /var/log/mentenova_backup_cron.log 2>&1
```

Ajusta la ruta a donde esté el proyecto y dale permiso de ejecución: `chmod +x scripts/*.sh`. El
resumen de cada ejecución queda en `$BACKUP_DIR/backup.log`. La salida completa queda en el archivo
de la redirección. Si cron no encuentra `pg_dump`, agrega al inicio del crontab
`PATH=/usr/lib/postgresql/18/bin:/usr/bin:/bin`.
