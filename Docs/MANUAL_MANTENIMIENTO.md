# Manual de mantenimiento de MenteNova

Tareas automáticas del sistema, copias de seguridad, restauración y qué hacer ante los problemas más
comunes. Complementa a [GUIA_DESPLIEGUE.md](GUIA_DESPLIEGUE.md) y [PLAN_MONITOREO.md](PLAN_MONITOREO.md).

## 1. Tareas programadas (cron de la aplicación)

Se ejecutan dentro de la aplicación con `@EnableScheduling` y `@Scheduled`
(`config/TareasConfig.java`, `tareas/TareasProgramadas.java`), en la zona horaria `APP_TIMEZONE`.

| Tarea | Cuándo | Variable | Qué hace |
|---|---|---|---|
| `recordatorios` | Cada 15 minutos (`0 */15 * * * *`) | `CRON_RECORDATORIOS` | Recordatorios de citas confirmadas |
| `citas-vencidas` | Todos los días a las 00:30 (`0 30 0 * * *`) | `CRON_CITAS_VENCIDAS` | Cierre de citas pendientes vencidas |

Formato del cron de Spring: `segundo minuto hora día-del-mes mes día-de-la-semana`.

### 1.1 Recordatorios

1. Busca las citas **CONFIRMADAS** que empiezan dentro de las próximas 24 horas.
2. Crea por cada una un registro en `notificacion` con tipo `RECORDATORIO` y estado `PENDIENTE`. Un índice único impide duplicarlo aunque la tarea corra muchas veces.
3. Cancela los recordatorios de citas que dejaron de estar confirmadas.
4. Envía los pendientes y los marca `ENVIADA` con su fecha de envío. Si un envío falla queda en `ERROR` y los demás continúan.

El modo de envío se elige con `NOTIFICACIONES_MODO`:

| Modo | Qué hace | Requisitos |
|---|---|---|
| `simulado` (por defecto) | Escribe el recordatorio en el log (`mentenova.notificaciones`); no sale ningún correo. Para desarrollo y demostraciones. | Ninguno |
| `correo` | Envía un correo por SMTP al paciente. Si el paciente no tiene correo, queda como aviso interno. | `MAIL_HOST` y `MAIL_FROM`; normalmente también `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD` |

Ejemplo para activar el envío real:

```powershell
$env:NOTIFICACIONES_MODO = 'correo'
$env:MAIL_HOST = 'smtp.tuproveedor.com'
$env:MAIL_PORT = '587'
$env:MAIL_USERNAME = 'citas@tucentro.pe'
$env:MAIL_PASSWORD = '<clave o contraseña de aplicación>'
$env:MAIL_FROM = 'citas@tucentro.pe'
```

Si el servidor de correo falla, la notificación queda en `ERROR`, las demás continúan y la aplicación
sigue funcionando. En modo `correo` la aplicación no arranca si faltan `MAIL_HOST` o `MAIL_FROM`.
El envío real está cubierto con pruebas unitarias, pero **no se probó contra un servidor SMTP real**:
antes de activarlo en producción, confirma una cita de prueba con tu propio correo y ejecuta la tarea.
El mensaje solo contiene fecha, hora, modalidad y psicólogo: nunca el motivo de la consulta.

### 1.2 Cierre de citas vencidas

1. Cancela las citas **PENDIENTES** cuya hora de fin pasó hace más de 60 minutos sin haber sido confirmadas. Las firma la cuenta técnica `sistema@mentenova.local`, deja el motivo en el historial y anula sus pagos pendientes.
2. **No toca** las citas CONFIRMADAS vencidas: pudieron haberse atendido. Solo las cuenta y deja un WARN para que recepción registre la asistencia.

### 1.3 Ver y ejecutar las tareas

- Pantalla **Monitoreo y tareas** (`/admin/sistema`): cron de cada tarea, última ejecución, duración, resultado y botón **Ejecutar ahora** (solo ADMINISTRADOR).
- `GET /actuator/scheduledtasks`: tareas registradas.
- `GET /actuator/health` (como administrador): componente `tareas`.
- Log: líneas `Inicio de tarea …` y `Fin de tarea … en N ms: …` con `tarea=<nombre>`.

Un error en una tarea no detiene la aplicación ni la siguiente ejecución: queda como ERROR en el log y
en el componente `tareas`.

Para desactivarlas (por ejemplo en una segunda instancia): `TAREAS_HABILITADAS=false`.

### 1.4 Gestión de usuarios

Pantalla **Usuarios** (`/admin/usuarios`, solo ADMINISTRADOR):

| Tarea | Cómo |
|---|---|
| Dar de alta a un administrador o recepcionista | **Nuevo usuario**. La contraseña inicial debe tener 8 a 72 caracteres con letras y números. |
| Dar de alta a un psicólogo | En el módulo **Psicólogos** (crea su cuenta y su ficha). |
| Cambiar datos o rol | **Gestionar** > guardar. El rol solo se cambia entre administrador y recepcionista. |
| Baja de personal | **Gestionar** > **Desactivar cuenta**. No se borra: se conserva su historial. |
| Usuario que olvidó su clave | **Gestionar** > **Restablecer contraseña**. |
| Usuario bloqueado por intentos fallidos | Espera 15 minutos o **Gestionar** > **Quitar bloqueo**. |

Reglas de seguridad: nadie puede desactivarse ni cambiarse el rol a sí mismo y siempre debe quedar un
administrador activo. Cada cambio queda en **Auditoría** (entidad `usuario`), sin la contraseña.

El bloqueo por intentos (`LOGIN_MAX_INTENTOS=5`, `LOGIN_MINUTOS_BLOQUEO=15`) se guarda en memoria:
reiniciar la aplicación quita todos los bloqueos.

## 2. Copias de seguridad

Scripts en `scripts/` (detalle de parámetros en [scripts/README.md](../scripts/README.md)).

| Script | Uso |
|---|---|
| `backup_postgres.ps1` / `.sh` | Backup con `pg_dump -Fc`, verificación y retención |
| `restaurar_backup.ps1` / `.sh` | Prueba de restauración en una base aparte |
| `programar_backup_windows.ps1` | Registra la tarea diaria en Windows |

### 2.1 Política

| Aspecto | Valor |
|---|---|
| Frecuencia | Diaria, 02:00 |
| Formato | `pg_dump -Fc` (comprimido, restaurable por partes) |
| Nombre | `mentenova_YYYYMMDD_HHmmss.dump` |
| Carpeta | `C:\MenteNova\backups` (Windows), `/var/backups/mentenova` (Linux) |
| Retención | 14 días (configurable) |
| Verificación | Automática tras cada backup (`pg_restore --list`) |
| Prueba de restauración | Mensual y antes de cada actualización |
| Copia externa | Semanal, fuera del servidor (disco externo o nube cifrada) |

Los backups contienen datos personales de pacientes: la carpeta debe ser accesible solo para quien
administra el sistema.

### 2.2 Clave de la base sin escribirla en comandos

Crea el archivo `pgpass` del usuario que ejecuta el backup:

```powershell
New-Item -ItemType Directory -Force "$env:APPDATA\postgresql" | Out-Null
Add-Content -Encoding ASCII "$env:APPDATA\postgresql\pgpass.conf" 'localhost:5432:mentenova:mentenova_app:TU_CLAVE'
Add-Content -Encoding ASCII "$env:APPDATA\postgresql\pgpass.conf" 'localhost:5432:*:postgres:CLAVE_POSTGRES'
```

En Linux: `~/.pgpass` con permisos `600`.

### 2.3 Backup manual

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\backup_postgres.ps1
```

```bash
./scripts/backup_postgres.sh
```

Cada ejecución agrega una línea a `backup.log` en la carpeta de backups:

```
2026-12-04 02:00:01 | OK | mentenova_20261204_020000.dump | 85.2 KB | 0.7 s | eliminados: 1
```

El script termina con código 0 si todo salió bien y 1 si falló. Un backup fallido no deja archivo a
medias y no borra los anteriores.

### 2.4 Programar el backup

**Windows (Programador de tareas):**

```powershell
# Ver qué se registraría, sin cambiar nada
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\programar_backup_windows.ps1 -SoloMostrar
# Registrar la tarea diaria a las 02:00
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\programar_backup_windows.ps1
# Probarla ahora
Start-ScheduledTask -TaskName 'MenteNova - Backup PostgreSQL'
```

Queda la tarea `MenteNova - Backup PostgreSQL`, visible en `taskschd.msc`.

**Linux (crontab -e):**

```cron
0 2 * * * BACKUP_DIR=/var/backups/mentenova RETENCION_DIAS=14 /opt/mentenova/scripts/backup_postgres.sh >> /var/log/mentenova_backup_cron.log 2>&1
```

### 2.5 Prueba de restauración

Un backup que nunca se restauró no está comprobado. El script lo carga en la base
`mentenova_restore_test` (no toca la real) y verifica las 15 tablas, el número de filas de las tablas
principales, los triggers y el dueño de las tablas.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\restaurar_backup.ps1 -Ultimo -Eliminar
```

```bash
./scripts/restaurar_backup.sh --ultimo --eliminar
```

`-Eliminar` borra la base de prueba al terminar si todo salió bien. Si en producción el dueño de las
tablas es `mentenova_owner`, agrega `-Dueno mentenova_owner`.

### 2.6 Restauración real ante un desastre

1. Detén la aplicación.
2. Restaura el backup elegido sobre la base de producción. El script exige `-Forzar` porque **reemplaza todos los datos actuales**:
   ```powershell
   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\restaurar_backup.ps1 C:\MenteNova\backups\mentenova_20261204_020000.dump -BaseDestino mentenova -Forzar
   ```
3. Vuelve a ejecutar `database\produccion\roles_minimo_privilegio.sql`.
4. Arranca la aplicación y verifica `actuator/health` y un inicio de sesión.

Se pierde lo registrado entre el backup y el incidente (como máximo 24 horas con backup diario).

## 3. Mantenimiento periódico

| Frecuencia | Tarea |
|---|---|
| Diaria | Revisar `/admin/sistema` y la última línea de `backup.log` |
| Semanal | Revisar `mentenova-error.log` y `mentenova-seguridad.log`; copiar un backup fuera del servidor |
| Mensual | Prueba de restauración; espacio en disco; citas confirmadas sin cierre |
| Trimestral | Actualizaciones de seguridad de Java, PostgreSQL y Spring Boot; cambio de la clave de `mentenova_app` |
| Anual | Revisar retención de logs, backups y de las tablas `auditoria` y `notificacion` |

Los logs se rotan y borran solos (30, 90 y 180 días). PostgreSQL ejecuta `autovacuum` por defecto; no
requiere mantenimiento manual con este volumen.

### Cambiar la clave del usuario de la base

```sql
ALTER ROLE mentenova_app PASSWORD '<nueva clave>';
```

Actualiza `DB_PASSWORD` en el entorno del servicio y el archivo `pgpass` de los backups; reinicia la aplicación.

### Aplicar un cambio de base de datos

Agrega el script numerado en `database/cambios/` (`003_….sql`), saca un backup, ejecútalo como dueño
y vuelve a correr `roles_minimo_privilegio.sql`. En desarrollo basta `database\actualizar_base_local.ps1`,
que lleva el control en la tabla `control_cambios`.

## 4. Problemas frecuentes

| Síntoma | Causa probable | Solución |
|---|---|---|
| La aplicación no arranca: `claims to not accept jdbcUrl, ${DB_URL}` | Perfil `prod` sin variables de entorno | Definir `DB_URL`, `DB_USERNAME` y `DB_PASSWORD` |
| No arranca: `Schema-validation: missing table/column` | Falta aplicar un script de `database/cambios/` | Aplicarlo y reiniciar |
| No arranca: `password authentication failed` | Clave de `DB_PASSWORD` incorrecta | Corregirla |
| `health` responde `DOWN` con `db` caído | PostgreSQL detenido o sin red | Iniciar el servicio `postgresql-x64-18` |
| Tarea `citas-vencidas` con error "Falta la cuenta técnica" | No se aplicó `002_flujo_citas_pagos_y_tareas.sql` | Aplicarlo |
| No se generan recordatorios | Tareas desactivadas o citas sin confirmar | Revisar `TAREAS_HABILITADAS` y el estado de las citas; ejecutar la tarea a mano |
| `permiso denegado a la tabla …` en el log | Tabla nueva sin permisos para la app | Ejecutar `roles_minimo_privilegio.sql` |
| Backup con `ERROR` en `backup.log` | Falta `pgpass`, clave cambiada o disco lleno | Leer el mensaje de la línea; corregir y relanzar |
| Peticiones lentas (WARN `Peticion lenta`) | Carga alta o consulta pesada | Ver rutas lentas en `/admin/sistema`; revisar el pool y el servidor |
| Un usuario no puede entrar | Cuenta inactiva, clave errónea o bloqueo por 5 intentos fallidos | Ver el motivo en `mentenova-seguridad.log`; en **Usuarios** reactivar, quitar el bloqueo o restablecer la clave |
| No arranca: `app.notificaciones.modo=correo necesita…` | Modo correo sin `MAIL_HOST` o `MAIL_FROM` | Definirlos o volver a `NOTIFICACIONES_MODO=simulado` |
| Recordatorios en `ERROR` | El servidor SMTP rechazó o no respondió | Ver el WARN `No se pudo enviar el recordatorio` en el log; revisar credenciales y puerto |

## 5. Cómo obtener las evidencias

| Evidencia | Pasos |
|---|---|
| Cron en ejecución | Deja la aplicación encendida 15 minutos y muestra en `logs\mentenova.log` las líneas `Inicio de tarea recordatorios (origen: planificador)` |
| Recordatorio generado | Confirma una cita para dentro de las próximas 24 h, pulsa **Ejecutar ahora** en `recordatorios` y consulta `SELECT id_cita, tipo, estado, fecha_envio FROM notificacion ORDER BY 1 DESC LIMIT 5;` |
| Cierre de vencidas | Con una cita pendiente de ayer, ejecuta `citas-vencidas` y muestra su historial: cancelada por `sistema@mentenova.local` |
| Backup | Ejecuta `scripts\backup_postgres.ps1` y captura la salida y `backup.log` |
| Restauración | Ejecuta `scripts\restaurar_backup.ps1 -Ultimo -Eliminar` y captura las verificaciones en verde |
| Programación | `programar_backup_windows.ps1` y captura de la tarea en `taskschd.msc` |
