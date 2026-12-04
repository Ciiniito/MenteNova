# Plan de monitoreo de MenteNova

Qué se vigila, con qué herramienta, cuáles son los umbrales y qué hacer cuando se superan.

## 1. Herramientas

| Herramienta | Dónde | Quién accede |
|---|---|---|
| Pantalla **Monitoreo y tareas** | `/mentenova/admin/sistema` | ADMINISTRADOR |
| Pantalla **Auditoría** | `/mentenova/admin/auditoria` | ADMINISTRADOR |
| Pantalla **Usuarios** | `/mentenova/admin/usuarios` (muestra las cuentas bloqueadas) | ADMINISTRADOR |
| Spring Boot Actuator | `/mentenova/actuator/health`, `/metrics`, `/info`, `/scheduledtasks` | `health` (solo estado): público. Lo demás: ADMINISTRADOR (sesión o HTTP Basic) |
| Logs en archivo | carpeta `LOG_PATH` (`logs/` en desarrollo) | Administrador del servidor |

No se publican `env`, `beans`, `heapdump`, `shutdown` ni `loggers`.

## 2. Logs

Configuración: `src/main/resources/logback-spring.xml`.

### 2.1 Archivos y rotación

| Archivo | Contenido | Rotación | Retención |
|---|---|---|---|
| `mentenova.log` | Todo desde INFO (en desarrollo también DEBUG del código propio) | Diaria y cada 10 MB, comprimido en `archivo/` | 30 días, máximo 1 GB |
| `mentenova-error.log` | Solo ERROR, con la traza completa | Diaria y cada 10 MB | 90 días, máximo 500 MB |
| `mentenova-seguridad.log` | Logins, logouts, accesos denegados, CSRF | Diaria y cada 10 MB | 180 días, máximo 500 MB |

### 2.2 Formato

Una línea por evento, con campos fijos separados por `|`:

```
2026-12-04T01:54:26.382-05:00 | INFO  | http-nio-8080-exec-9 | req=tarea-71f14abf | usr=ad***@demo.mentenova.local | ip=127.0.0.1 | tarea=recordatorios | mentenova.tareas | Fin de tarea recordatorios en 14 ms: generados=1 enviados=1 errores=0 cancelados=0
```

`req` es el identificador de la petición (también va en la cabecera `X-Request-Id` de la respuesta), lo
que permite seguir todo lo que ocurrió en una misma petición o ejecución de tarea.

### 2.3 Niveles

| Nivel | Cuándo se usa | Ejemplos |
|---|---|---|
| ERROR | Algo falló y requiere revisión | Excepción no controlada; tarea programada con error; no se pudo auditar un login |
| WARN | Situación anómala que el sistema resolvió | Login fallido; cuenta bloqueada por intentos; usuario activado, desactivado, con rol o clave cambiados; acceso denegado; CSRF; petición lenta (> 2 s) o con 5xx; pago anulado; asistencia corregida; citas confirmadas vencidas sin cierre; rechazo de un trigger |
| INFO | Operaciones de negocio y ciclo de vida | Cita registrada, confirmada, cancelada, reprogramada; pago registrado; login exitoso; inicio y fin de cada tarea |
| DEBUG | Detalle para diagnóstico (solo desarrollo) | Una línea por petición HTTP con ruta, estado y duración |

En producción (`prod`) el código propio registra desde INFO y las librerías desde WARN.

### 2.4 Datos que nunca se registran

Contraseñas, hashes, tokens de sesión o CSRF, números de documento, motivos de consulta ni datos
clínicos. Los correos se enmascaran (`ro***@dominio`). Las operaciones se identifican por id
(`cita=593 usuario=1`).

## 3. Métricas

Consulta: `GET /mentenova/actuator/metrics/<nombre>` (añade `?tag=clave:valor` para filtrar).

### 3.1 Salud

| Componente (`/actuator/health`) | Qué indica |
|---|---|
| `db` | Conexión con PostgreSQL |
| `diskSpace` | Espacio libre en disco (alerta bajo 10 MB) |
| `tareas` | Última ejecución de cada tarea programada y si terminó con error |
| `ping` | La aplicación responde |

### 3.2 Técnicas

| Métrica | Qué mide |
|---|---|
| `http.server.requests` | Cantidad y tiempo de respuesta por ruta, método y estado. Publica percentiles 50, 95 y 99 y los cortes de 500 ms y 2 s |
| `jvm.memory.used`, `jvm.memory.max` | Memoria de la JVM (`?tag=area:heap`) |
| `jvm.gc.pause` | Pausas del recolector de basura |
| `jvm.threads.live` | Hilos activos |
| `process.cpu.usage`, `system.cpu.usage` | Uso de CPU |
| `hikaricp.connections.active`, `.pending`, `.max` | Pool de conexiones a la base |
| `process.uptime` | Tiempo encendida |

### 3.3 De negocio y seguridad (propias)

| Métrica | Etiquetas | Qué mide |
|---|---|---|
| `mentenova.citas.agendamiento` | `operacion` (registrar, reprogramar), `resultado` | Tiempo que toma agendar, con percentiles |
| `mentenova.citas.operaciones` | `operacion`, `resultado` | Confirmaciones, cancelaciones, asistencias, correcciones |
| `mentenova.pagos.registrados`, `mentenova.pagos.monto` | `estado` | Pagos registrados y monto acumulado |
| `mentenova.recordatorios` | `resultado` (generado, enviado, error, cancelado) | Recordatorios procesados |
| `mentenova.tareas.duracion` | `tarea`, `resultado` | Duración y resultado de cada tarea programada |
| `mentenova.seguridad.login` | `resultado` (exito, fallido, bloqueado) | Intentos de inicio de sesión y bloqueos por exceso de intentos |
| `mentenova.seguridad.acceso.denegado` | `motivo` (rol, csrf) | Accesos rechazados |

## 4. Tiempo de respuesta (RNF05: máximo 2 segundos)

Se mide de tres formas:

1. **Pantalla Monitoreo y tareas**: porcentaje de peticiones atendidas en 2 s o menos, percentil 95 y las rutas más lentas.
2. **Logs**: cada petición que supera 2000 ms (`UMBRAL_LENTO_MS`) deja un WARN `Peticion lenta metodo=… ruta=… duracionMs=…`.
3. **Prueba automática**: `SeguridadIT.lasPantallasPrincipalesRespondenEnMenosDeDosSegundos` mide dashboard, agenda, citas, pagos, reportes y monitoreo contra la base real y falla si alguna pasa de 2 s.

Medición local con los datos demo (591 citas): las pantallas respondieron entre 15 y 120 ms.

## 5. Alertas y umbrales

| Indicador | Advertencia | Crítico | Acción |
|---|---|---|---|
| `health.status` | — | distinto de `UP` | Revisar `components`; si es `db`, comprobar el servicio PostgreSQL y la red |
| Peticiones dentro de 2 s (RNF05) | menos de 99 % | menos de 95 % | Ver rutas lentas en `/admin/sistema`; revisar consultas y carga del servidor |
| Percentil 95 de `http.server.requests` | más de 1 s | más de 2 s | Igual que la anterior |
| Respuestas 5xx | 1 en una hora | más de 5 en una hora | Buscar el `req=` en `mentenova-error.log` |
| Memoria heap usada / máxima | más de 80 % | más de 90 % sostenido 10 min | Revisar fugas; aumentar `-Xmx`; reiniciar en ventana |
| `hikaricp.connections.pending` | mayor que 0 sostenido | mayor que 5 | Subir `DB_POOL_MAX` o revisar consultas lentas |
| Espacio en disco | menos de 20 % libre | menos de 10 % libre | Limpiar logs y backups antiguos |
| Logins fallidos (`mentenova.seguridad.login`, `resultado:fallido`) | 10 en 15 min | 30 en 15 min o 5 seguidos del mismo correo | Revisar `mentenova-seguridad.log` por IP; bloquear la IP en el proxy; desactivar la cuenta afectada |
| Cuentas bloqueadas (`mentenova.seguridad.login`, `resultado:bloqueado`) | 1 | 3 en una hora | Ver `Cuenta bloqueada temporalmente` en `mentenova-seguridad.log`; confirmar con el usuario y retirar el bloqueo desde **Usuarios** si corresponde |
| Registro con correo ya existente (log de seguridad) | 5 en una hora | 20 en una hora | Posible sondeo de cuentas: revisar la IP y limitar `/registro` en el proxy |
| Accesos denegados | 10 en una hora del mismo usuario | cualquier `motivo=csrf` repetido | Verificar si es un error de permisos o un intento de abuso |
| Tarea programada con error (`health.components.tareas.details.conErrores`) | 1 fallo | 2 fallos seguidos | Ver el ERROR con `tarea=` en el log; ejecutar la tarea a mano desde `/admin/sistema` |
| Recordatorios con `resultado:error` | más de 0 | más de 10 % de los generados | Revisar el canal de envío |
| Citas confirmadas vencidas sin cierre | más de 0 al iniciar el día | más de 10 | Recepción debe registrar asistencia o inasistencia |
| Backup diario (`backup.log`) | — | sin línea `OK` en las últimas 26 h | Ver [MANUAL_MANTENIMIENTO.md](MANUAL_MANTENIMIENTO.md) |

Las alertas hoy se revisan en la pantalla de monitoreo y en los logs. Los endpoints de Actuator
permiten conectar más adelante una herramienta externa (Prometheus/Grafana, Uptime Kuma o un script
programado con `curl`) usando un usuario administrador por HTTP Basic sobre HTTPS.

## 6. Rutina de revisión

| Frecuencia | Qué revisar | Responsable |
|---|---|---|
| Diaria (2 min) | `/admin/sistema`: salud en verde, tareas sin error, peticiones dentro de 2 s | Administrador |
| Diaria | `backup.log`: última línea `OK` | Administrador |
| Semanal | `mentenova-error.log` y `mentenova-seguridad.log`: errores repetidos, logins fallidos | Administrador |
| Semanal | `/admin/auditoria`: anulaciones de pagos, correcciones de asistencia y cambios en usuarios (entidad `usuario`) | Administrador |
| Mensual | Prueba de restauración del backup; espacio en disco; actualizaciones de seguridad | Administrador |

## 7. Cómo obtener las evidencias

Con la aplicación en marcha (`java -jar target\mentenova-1.0.0.jar`) y el usuario
`admin@demo.mentenova.local` / `Demo1234!`:

| Evidencia | Pasos |
|---|---|
| Panel de monitoreo | Menú **Monitoreo y tareas**: captura de salud, JVM, tiempos y tareas |
| Health público | `curl http://localhost:8080/mentenova/actuator/health` → `{"status":"UP"}` |
| Health con detalle | `curl -u admin@demo.mentenova.local:Demo1234! http://localhost:8080/mentenova/actuator/health` |
| Restricción | `curl -i http://localhost:8080/mentenova/actuator/metrics` → 401; con `recepcion@demo.mentenova.local` → 403 |
| Memoria JVM | `curl -u admin@…:Demo1234! "http://localhost:8080/mentenova/actuator/metrics/jvm.memory.used?tag=area:heap"` |
| Tiempos de respuesta | `curl -u admin@…:Demo1234! http://localhost:8080/mentenova/actuator/metrics/http.server.requests` |
| Logs estructurados | Abre `logs\mentenova.log` después de registrar y confirmar una cita |
| Log de seguridad | Falla un login y entra a una ruta prohibida; abre `logs\mentenova-seguridad.log` |
| Rotación | Muestra `logback-spring.xml` y, tras unos días de uso, la carpeta `logs\archivo\` |
