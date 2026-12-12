# Guía de despliegue de MenteNova

Cómo compilar, configurar y poner en marcha MenteNova en un servidor, paso a paso.
Probado con JDK 17+ (compila con destino Java 17; verificado también sobre JDK 27), Maven 3.9.16
(incluido como *wrapper*: no hay que instalar Maven) y PostgreSQL 15 o superior (verificado en 18.7).

## 1. Compilar el ejecutable

Desde la raíz del proyecto. En Linux usa `./mvnw` en lugar de `.\mvnw.cmd`.

| Objetivo | Comando | Resultado |
|---|---|---|
| Jar **con** pruebas unitarias | `.\mvnw.cmd clean package` | 208 pruebas, luego `target\mentenova-1.0.0.jar` |
| Jar **sin** pruebas | `.\mvnw.cmd clean package -DskipTests` | `target\mentenova-1.0.0.jar` |
| Jar con pruebas unitarias, de integración y cobertura | `.\mvnw.cmd clean verify -Pintegracion` | además `target\site\jacoco\index.html` |

El jar es autónomo (incluye Tomcat). Las pruebas de integración necesitan la base `mentenova_test`
(ver [REPORTE_PRUEBAS_Y_SEGURIDAD.md](REPORTE_PRUEBAS_Y_SEGURIDAD.md)).

## 2. Base de datos

### 2.1 Roles (una sola vez, como `postgres`)

Se usan dos roles. El **dueño** crea tablas y triggers y solo se usa para desplegar scripts.
La **aplicación** se conecta con otro rol que solo lee y escribe datos.

```sql
CREATE ROLE mentenova_owner LOGIN PASSWORD '<clave del dueño>';
CREATE ROLE mentenova_app   LOGIN PASSWORD '<clave de la aplicación>'
       NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT CONNECTION LIMIT 30;
CREATE DATABASE mentenova OWNER mentenova_owner ENCODING 'UTF8';
```

### 2.2 Scripts SQL, en este orden (como `mentenova_owner`)

```powershell
$psql = 'C:\Program Files\PostgreSQL\18\bin\psql.exe'
& $psql -h localhost -U mentenova_owner -d mentenova -v ON_ERROR_STOP=1 -f database\mentenova_schema.sql
& $psql -h localhost -U mentenova_owner -d mentenova -v ON_ERROR_STOP=1 -f database\cambios\001_auditoria_paciente.sql
& $psql -h localhost -U mentenova_owner -d mentenova -v ON_ERROR_STOP=1 -f database\cambios\002_flujo_citas_pagos_y_tareas.sql
& $psql -h localhost -U mentenova_owner -d mentenova -v ON_ERROR_STOP=1 -v app=mentenova_app -f database\produccion\roles_minimo_privilegio.sql
```

| Script | Qué hace |
|---|---|
| `mentenova_schema.sql` | Las 15 tablas, catálogos, índices y triggers (anti-solapamiento, auditoría). |
| `cambios/001_auditoria_paciente.sql` | Auditoría de pacientes. |
| `cambios/002_flujo_citas_pagos_y_tareas.sql` | Cuenta técnica `sistema@mentenova.local` (inactiva, sin acceso), trigger de estados finales (RN06), un solo pago activo por cita, auditoría de pagos, recordatorio único por cita. |
| `cambios/003_auditoria_usuario.sql` | Auditoría de la tabla `usuario` (altas, roles, activación, cambio de clave) sin copiar nunca el hash de la contraseña. |
| `produccion/roles_minimo_privilegio.sql` | Permisos del usuario de aplicación. Vuelve a ejecutarlo cuando un script nuevo cree tablas. |

**No** cargues en producción `reportes_datos_demo.sql` ni `database/demo/`: son datos ficticios con la
clave pública `Demo1234!`.

**Primer administrador.** Es la única cuenta que se crea por SQL; el resto del personal se da de alta
desde la pantalla **Usuarios** (`/admin/usuarios`). Genera el hash BCrypt de la clave inicial con cualquier
generador BCrypt de costo 10 (por ejemplo `htpasswd -bnBC 10 "" 'ClaveInicial2026'`; se aceptan los prefijos
`$2a$`, `$2b$` y `$2y$`) e insértalo:

```sql
INSERT INTO usuario (id_rol, nombres, apellidos, correo, password_hash, activo)
VALUES ((SELECT id_rol FROM rol WHERE nombre = 'ADMINISTRADOR'), 'Nombre', 'Apellido',
        'admin@tucentro.pe', '<hash BCrypt>', TRUE);
```

Después entra con esa cuenta y cambia la clave desde **Usuarios > Gestionar > Restablecer contraseña**.

### 2.3 Permisos que quedan para `mentenova_app`

| Tablas | Permisos |
|---|---|
| `cita`, `paciente`, `pago`, `atencion`, `notificacion`, `especialidad` | SELECT, INSERT, UPDATE |
| `disponibilidad`, `excepcion_disponibilidad`, `psicologo`, `psicologo_especialidad`, `usuario` | SELECT, INSERT, UPDATE, DELETE |
| `auditoria`, `historial_cita` | SELECT, INSERT (no se pueden modificar ni borrar) |
| `rol`, `estado_cita` | SELECT |

No puede crear, alterar ni borrar tablas, ni tocar triggers. Verificado: con este usuario pasan las
43 pruebas de integración y `DROP TABLE pago`, `UPDATE auditoria`, `DELETE FROM cita` y `CREATE TABLE`
responden "permiso denegado".

> En desarrollo, `database\actualizar_base_local.ps1` deja a `mentenova_app` como dueño de las tablas
> por comodidad. Eso es solo para la PC local.

## 3. Configuración por variables de entorno

No hay credenciales en el código ni en el jar. Plantilla: [`.env.example`](../.env.example).

| Variable | Obligatoria en `prod` | Valor por defecto | Para qué |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | sí (`prod`) | sin perfil = desarrollo | Activa `application-prod.properties`. |
| `DB_URL` | **sí** | — | `jdbc:postgresql://host:5432/mentenova` |
| `DB_USERNAME` | **sí** | — | Usuario de aplicación (`mentenova_app`). |
| `DB_PASSWORD` | **sí** | — | Su clave. |
| `APP_TIMEZONE` | no | `America/Lima` | Zona horaria de citas, recordatorios y cron. |
| `SERVER_PORT` | no | `8080` | Puerto HTTP. |
| `LOG_PATH` | no | `/var/log/mentenova` (prod), `logs` (dev) | Carpeta de logs. |
| `COOKIE_SECURE` | no | `true` (prod) | Cookie de sesión solo por HTTPS. Ponla en `false` solo si no hay HTTPS. |
| `DB_POOL_MAX` | no | `20` (prod) | Conexiones máximas del pool. |
| `TAREAS_HABILITADAS` | no | `true` | Apaga los cron (útil con varias instancias). |
| `CRON_RECORDATORIOS`, `CRON_CITAS_VENCIDAS` | no | cada 15 min; 00:30 | Horarios de las tareas. |
| `UMBRAL_LENTO_MS` | no | `2000` | Umbral de "petición lenta" en los logs (RNF05). |
| `LOGIN_MAX_INTENTOS`, `LOGIN_MINUTOS_BLOQUEO` | no | `5`, `15` | Fallos seguidos que bloquean un correo y duración del bloqueo. |
| `NOTIFICACIONES_MODO` | no | `simulado` | `correo` envía los recordatorios por SMTP. |
| `MAIL_HOST`, `MAIL_FROM` | solo con modo `correo` | — | Servidor SMTP y dirección remitente. Sin ellos la aplicación no arranca en ese modo. |
| `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD` | no | `587`, vacío, vacío | Puerto y credenciales del SMTP (STARTTLS activado). |

Con el perfil `prod`, si falta `DB_URL`, `DB_USERNAME` o `DB_PASSWORD` la aplicación **no arranca**
(falla rápido en vez de conectarse a una base equivocada; el log muestra `claims to not accept jdbcUrl, ${DB_URL}`). Sin perfil se usan los valores de desarrollo
local (`localhost`, `mentenova_app`).

## 4. Arrancar

**Windows (PowerShell):**

```powershell
$env:SPRING_PROFILES_ACTIVE = 'prod'
$env:DB_URL = 'jdbc:postgresql://localhost:5432/mentenova'
$env:DB_USERNAME = 'mentenova_app'
$env:DB_PASSWORD = '<clave>'
$env:APP_TIMEZONE = 'America/Lima'
$env:LOG_PATH = 'C:\MenteNova\logs'
java -jar target\mentenova-1.0.0.jar
```

**Linux (servicio systemd)**, archivo `/etc/systemd/system/mentenova.service`:

```ini
[Unit]
Description=MenteNova
After=network.target postgresql.service

[Service]
User=mentenova
EnvironmentFile=/etc/mentenova/mentenova.env
ExecStart=/usr/bin/java -jar /opt/mentenova/mentenova-1.0.0.jar
SuccessExitStatus=143
Restart=on-failure

[Install]
WantedBy=multi-user.target
```

`/etc/mentenova/mentenova.env` es una copia de `.env.example` con permisos `600`.
Luego: `sudo systemctl enable --now mentenova`.

La aplicación queda en `http://SERVIDOR:8080/mentenova/login`. Para publicarla, ponla detrás de un
proxy HTTPS (Nginx o IIS) que reenvíe a `localhost:8080`.

## 5. Verificar el despliegue

| Comprobación | Cómo | Resultado esperado |
|---|---|---|
| Arrancó | log de consola | `Started MenteNovaApplication in N seconds` |
| Salud | `curl http://localhost:8080/mentenova/actuator/health` | `{"status":"UP"}` |
| Base de datos | `curl -u admin@...:clave http://localhost:8080/mentenova/actuator/health` | `components.db.status = UP` |
| Versión desplegada | `curl -u admin@...:clave .../actuator/info` | versión y fecha de compilación |
| Logs | carpeta `LOG_PATH` | `mentenova.log`, `mentenova-error.log`, `mentenova-seguridad.log` |
| Tareas | pantalla **Monitoreo y tareas** (`/admin/sistema`) | las dos tareas con su cron |

## 6. Actualizar a una versión nueva

1. Saca un backup: `scripts\backup_postgres.ps1` (ver [MANUAL_MANTENIMIENTO.md](MANUAL_MANTENIMIENTO.md)).
2. Aplica los scripts nuevos de `database/cambios/` como `mentenova_owner` y vuelve a ejecutar `roles_minimo_privilegio.sql`.
3. Detén el servicio, reemplaza el jar y arráncalo.
4. Repite la verificación de la sección 5.

Para volver atrás: restaura el jar anterior y, si el script de cambios no es compatible, el backup del paso 1.

## 7. Evidencias sugeridas para el informe

- Captura de `.\mvnw.cmd clean package` terminando en `BUILD SUCCESS` (con y sin `-DskipTests`).
- Captura del arranque con `SPRING_PROFILES_ACTIVE=prod` y de `actuator/health`.
- Captura del intento de arranque en `prod` **sin** `DB_PASSWORD` (muestra que no hay clave embebida).
- Salida de `roles_minimo_privilegio.sql` (tabla de permisos) y de un `DROP TABLE pago` denegado.
