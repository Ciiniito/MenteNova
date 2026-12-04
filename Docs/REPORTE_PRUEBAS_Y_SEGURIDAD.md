# Reporte de pruebas y seguridad de MenteNova

Fecha de ejecución: 4 de diciembre de 2026. Entorno: Windows 11, JDK 27 (código compilado para Java 17),
Spring Boot 3.2.5, PostgreSQL 18.7.

## 1. Resumen

| Tipo | Cantidad | Resultado | Comando |
|---|---|---|---|
| Pruebas unitarias y de capa web (JUnit 5, Mockito, MockMvc) | 208 | 208 aprobadas | `.\mvnw.cmd test` |
| Pruebas de integración con PostgreSQL real (`@SpringBootTest`) | 43 | 43 aprobadas | `.\mvnw.cmd verify -Pintegracion` |
| **Total** | **251** | **0 fallos, 0 omitidas** | |

Cobertura de las pruebas unitarias (JaCoCo, `target\site\jacoco\index.html`): 69 % de líneas,
67 % de instrucciones, 55 % de ramas. Los servicios de negocio (citas, pagos, disponibilidad, reportes,
tareas) son los más cubiertos; lo menos cubierto son los repositorios SQL, que se ejercitan en las
pruebas de integración (no suman a ese porcentaje).

Las 43 pruebas de integración también pasan conectándose con un usuario de base de datos de
privilegios mínimos (sección 4.6).

## 2. Cómo ejecutar las pruebas

```powershell
# Unitarias (no necesitan base de datos)
.\mvnw.cmd test

# Integración: primero crea la base de pruebas (una sola vez)
.\database\actualizar_base_local.ps1 -BaseDatos mentenova_test -ClavePostgres <clave de postgres>
.\mvnw.cmd verify -Pintegracion

# Una sola clase
.\mvnw.cmd test "-Dtest=PagoServiceTest"
```

Las pruebas de integración usan la base `mentenova_test` (perfil `it`,
`src/test/resources/application-it.properties`), nunca la de desarrollo. Cada prueba corre en una
transacción que se revierte, así que no dejan datos. Los reportes quedan en `target\surefire-reports`
(unitarias) y `target\failsafe-reports` (integración).

## 3. Pruebas funcionales por requisito

### 3.1 Disponibilidad (RN02, RN03)

| Clase | Qué comprueba |
|---|---|
| `CalculadorDisponibilidadTest` (6) | Unión de franjas, resta de ocupaciones, bordes `[inicio, fin)`, bloqueo total, tramos inválidos. |
| `DisponibilidadServiceTest` (10) | Franjas activas por día y modalidad; un **BLOQUEO** quita tiempo; una **HABILITACION** lo agrega; las citas activas ocupan al profesional; psicólogo inactivo sin disponibilidad; reserva válida, fuera de horario, en horario bloqueado, cruzada con otra cita y con horas invertidas. |
| `FlujoCitasIT.rn02_…`, `rn03_…` | Con la base real: cita en domingo o a las 06:00 rechazada; con un BLOQUEO se rechaza y con una HABILITACION se acepta. |

### 3.2 Rechazo de solapamientos (RN01)

| Prueba | Qué comprueba |
|---|---|
| `CitaServiceTest` (9, ya existía) | Registro, orden de validaciones, cruce del paciente, traducción del error del trigger. |
| `FlujoCitasIT.rn01_elServicioRechaza…` | Segunda cita 09:30–10:30 sobre una 09:00–10:00 del mismo psicólogo: rechazada. |
| `FlujoCitasIT.rn01_dosCitasConsecutivas…` | 09:00–10:00 y 10:00–11:00 se aceptan (no se solapan). |
| `FlujoCitasIT.rn01_elTriggerDeLaBase…` | Un `INSERT` directo que burla la aplicación es rechazado por `trg_cita_anti_solapamiento`. |
| `FlujoCitasIT.rn01_unaCitaCancelada…` | Solo cuentan PENDIENTE y CONFIRMADA: una cancelada libera el horario. |

### 3.3 Reprogramación con historial y ciclo de la cita (RN04–RN06)

| Prueba | Qué comprueba |
|---|---|
| `CitaFlujoServiceTest` (19) | Confirmar solo pendientes; cancelar exige motivo (5–250 caracteres) y anula pagos pendientes; una confirmada ya iniciada no se cancela; **reprogramar** deja la original como REPROGRAMADA, crea la nueva en el mismo estado, escribe ambos historiales y traslada el pago; no se reprograma al mismo horario ni sin disponibilidad ni sin motivo; asistencia solo en confirmadas y desde la hora de inicio; el psicólogo solo registra **sus** citas; corrección ATENDIDA↔NO_ASISTIO solo con motivo; acciones disponibles según estado y rol. |
| `FlujoCitasIT.flujoCompleto_…` | Con la base real: registrar → confirmar → pagar → reprogramar → cancelar. Verifica estados, eventos `CREADA, CONFIRMADA, REPROGRAMADA`, fechas anterior y nueva, traslado del pago y filas de auditoría con el usuario. |
| `FlujoCitasIT.rn06_…` (2) | Una cita ATENDIDA no se cancela; el trigger `trg_cita_estado_final` impide volverla a PENDIENTE incluso por SQL directo; el administrador puede corregir la asistencia con motivo. |
| `ValidadorDatosClinicosTest` (16) | RN07: motivos y observaciones con términos clínicos (diagnóstico, medicación, CIE-10, DSM…) se rechazan; los administrativos se aceptan. |

### 3.4 Pagos

| Prueba | Qué comprueba |
|---|---|
| `PagoServiceTest` (17) | Monto válido; **monto 0 aceptado**; **monto negativo rechazado** sin tocar la base; monto vacío, con más de 2 decimales o excesivo; medio fuera del catálogo; número de operación obligatorio en tarjeta, transferencia, Yape y Plin al cobrar; no se cobra una cita cancelada o reprogramada; un solo pago activo por cita; cobrar un pendiente; no cobrar dos veces; anular exige motivo y queda auditado; filtro por defecto. |
| `FlujoCitasIT.pagos_…` (2) | La base también rechaza montos negativos (`ck_pago_monto`) y un segundo pago activo (`uq_pago_activo_por_cita`). |

### 3.5 Indicadores de reportes

`ReporteServiceTest` (8): tasa de inasistencia = no asistió / (atendidas + no asistió); tasa de
cancelación = canceladas / registradas; redondeo a un decimal; sin datos la tasa queda vacía (no divide
entre cero); totales por estado; periodo por defecto (mes actual); filtros no permitidos se descartan;
detalle limitado a 500 filas; tendencia semanal que completa con cero las semanas sin citas;
agrupación mensual en periodos largos.

### 3.6 Tareas programadas

`TareasMantenimientoTest` (5) y `FlujoCitasIT.recordatorios_…` / `mantenimiento_…`: recordatorios de las
próximas 24 h generados una sola vez y marcados ENVIADA; un fallo de envío no detiene a los demás;
citas pendientes vencidas canceladas con la cuenta del sistema; las confirmadas vencidas solo se avisan.

### 3.7 Gestión de usuarios y roles

| Prueba | Qué comprueba |
|---|---|
| `UsuarioAdminServiceTest` (19) | Alta de personal con la clave cifrada y auditada; desde esta pantalla solo se crean administradores y recepcionistas; correo repetido o inválido; política de contraseña; cambio de rol; nadie cambia su propio rol ni se desactiva a sí mismo; siempre queda un administrador activo; el rol de psicólogos y pacientes no se altera aunque el formulario llegue manipulado; restablecer la clave genera un hash nuevo y quita el bloqueo; la cuenta técnica no se puede gestionar. |
| `UsuariosIT` (8) | Con la base real: las pantallas cargan; un recepcionista recibe 403 al listar o crear; la cuenta nueva inicia sesión; la auditoría registra quién la creó **sin** el hash; desactivar impide el ingreso; restablecer la clave invalida la anterior; el administrador no puede desactivarse. |

## 4. Verificación de seguridad

### 4.1 Contraseñas (solo BCrypt)

| Verificación | Resultado |
|---|---|
| `SecurityConfig.passwordEncoder()` es `BCryptPasswordEncoder` (costo 10, sal aleatoria) | Cumple. `SeguridadAccesoTest.lasContrasenasSeGuardanSoloComoHashBcryptConSal`: hash `$2a$10$…` de 60 caracteres, distinto en cada cifrado. |
| Todos los usuarios activos de la base tienen hash BCrypt | Cumple. `SeguridadIT.todasLasContrasenasEstanGuardadasComoHashBcrypt`. |
| Ninguna contraseña en texto plano en código, logs o propiedades | Cumple. Los logs enmascaran el correo (`ad***@dominio`) y nunca registran la clave. |
| Cuenta técnica de las tareas | `sistema@mentenova.local` está inactiva y sin hash válido: no puede iniciar sesión (probado). |

Se endureció el registro: contraseña de 8 a 72 caracteres con letras y números, y correo normalizado a
minúsculas (igual que el índice único de la base). La misma política se aplica a las cuentas que crea el
administrador y al restablecer contraseñas. La auditoría de la tabla `usuario` nunca copia el hash: solo
anota `clave_cambiada`.

### 4.2 Control de acceso por rol (RBAC)

Dos capas: rutas en `SecurityConfig` y `@PreAuthorize` en los servicios.
`SeguridadAccesoTest` prueba la matriz con 20 casos negativos y 11 positivos:

| Rol | No puede (responde 403) | Puede |
|---|---|---|
| PSICOLOGO | `/reportes/ingresos`, `/api/reportes/ingresos`, `/reportes`, `/citas`, `/citas/{id}`, `/pagos`, `/dashboard`, disponibilidad de otro psicólogo, `/admin/**` | `/agenda` (solo sus citas) |
| RECEPCIONISTA | `/reportes/ingresos`, `/admin/usuarios` (listar y crear), `/admin/roles`, `/admin/auditoria`, `/admin/sistema`, `/actuator/metrics`, `/actuator/info` | `/citas`, `/pagos`, `/reportes`, `/dashboard` |
| PACIENTE | `/citas`, `/agenda`, `/pagos`, `/reportes` | `/mis-citas` |
| ADMINISTRADOR | — | todo lo anterior, auditoría, monitoreo, Actuator |

Citas de otros psicólogos: `AccesoPsicologoService` fija el filtro de la agenda al psicólogo de la sesión
(rechaza otro id) y `CitaService.registrarAtencion` rechaza una cita ajena
(`CitaFlujoServiceTest.unPsicologoNoRegistraCitasDeOtroProfesional`). Comprobado también a mano:
`psicologo2` recibe 403 al marcar la asistencia de una cita de otro profesional.

### 4.3 CSRF

| Verificación | Resultado |
|---|---|
| CSRF activo en todos los POST (antes del cambio solo cubría parte de las rutas) | Cumple. `SecurityConfig`: `csrf(withDefaults())`. |
| POST sin token o con token inválido → 403 | Cumple. `SeguridadAccesoTest.unPostSinTokenCsrfEsRechazado`. |
| El login también exige token | Cumple. `elLoginTambienExigeCsrf`. |
| Con token válido se procesa | Cumple. `unPostConTokenCsrfValidoSeProcesa`. |
| Los formularios incluyen el token | Cumple. Thymeleaf lo agrega con `th:action`. |
| Queda registrado | `mentenova-seguridad.log`: `Acceso denegado motivo=csrf …`. |

### 4.4 Inyección SQL

Todas las consultas usan parámetros: JPA / Spring Data y `NamedParameterJdbcTemplate` con `:parametro`.
No se concatena texto del usuario en ningún SQL. Los filtros de lista cerrada (estado, modalidad, medio de
pago, entidad) se comparan contra un catálogo antes de llegar a la consulta.

`SeguridadIT` lo prueba contra la base real:

- Login con `' OR '1'='1' --` como correo o como clave: rechazado igual que una clave errónea.
- Búsquedas en `/pacientes`, `/citas`, `/pagos` y `/admin/auditoria` con `'; DROP TABLE …; --`,
  `' OR 1=1` y `UNION SELECT password_hash FROM usuario`: responden 200, no devuelven hashes y las
  tablas conservan el mismo número de filas.

### 4.5 Manejo seguro de errores

| Verificación | Resultado |
|---|---|
| Sin stacktrace ni mensajes internos al usuario | Cumple. `server.error.include-stacktrace=never`, `include-message=never`, `include-exception=false`; páginas propias `error/403`, `404`, `4xx`, `5xx`. |
| Login no revela si el correo existe | Cumple. Correo inexistente, clave errónea, cuenta inactiva e inyección redirigen todos a `/login?error=true` con el mismo mensaje (`SeguridadIT.elLoginFallidoRespondeSiempreIgual`, 5 casos). El motivo real solo queda en el log de seguridad. |
| El registro no revela si el correo existe | Cumple. `/registro` responde con el mismo mensaje y la misma redirección si el correo es nuevo o ya estaba registrado, y calcula el hash en ambos casos para que el tiempo sea similar (`RegistroControllerTest`, `UsuariosIT.elRegistroRespondeIgual…`). El intento sobre un correo existente queda en `mentenova-seguridad.log`. |
| Recurso inexistente | 404 sin nombres de clases ni SQL (`unRecursoInexistenteNoMuestraDetallesInternos`). |
| Errores de la base | Los servicios los traducen a mensajes genéricos ("No se pudo registrar…"); el detalle va al log. |

### 4.6 Límite de intentos de inicio de sesión

| Verificación | Resultado |
|---|---|
| 5 fallos seguidos bloquean el correo 15 minutos (`LOGIN_MAX_INTENTOS`, `LOGIN_MINUTOS_BLOQUEO`) | Cumple. `IntentosLoginServiceTest` (7) y `UsuariosIT.cincoIntentosFallidosBloquean…`: con la cuenta bloqueada ni la clave correcta entra. |
| El bloqueo no revela nada | Cumple. La respuesta sigue siendo `/login?error=true`, y también se cuentan los correos que no existen. |
| El bloqueo no se alarga con más intentos y termina solo | Cumple (probado con un reloj controlado). |
| Un ingreso correcto reinicia el contador; el administrador puede retirar el bloqueo | Cumple. Botón **Quitar bloqueo** en Usuarios; restablecer la clave o reactivar la cuenta también lo retira. |
| Queda registrado | `mentenova-seguridad.log`: `Cuenta bloqueada temporalmente usuario=…`; métrica `mentenova.seguridad.login` con `resultado=bloqueado`. |

Limitaciones: el contador vive en memoria (se reinicia con la aplicación y no se comparte entre varias
instancias) y se lleva por correo, no por IP: alguien que conozca un correo puede bloquear esa cuenta
15 minutos a propósito. Para un despliegue expuesto a Internet conviene añadir un límite por IP en el proxy.

### 4.7 Otras medidas

- Cookie de sesión `HttpOnly`, `SameSite=Lax` y `Secure` en producción; cabeceras `X-Frame-Options: DENY` y `Referrer-Policy: same-origin`.
- Actuator: `health` público solo con el estado; detalles, `metrics`, `info` y `scheduledtasks` solo ADMINISTRADOR; `env`, `beans`, `heapdump`, `shutdown`, `loggers` no están publicados (`SeguridadIT`, 4 pruebas).
- Usuario de base de datos con privilegios mínimos (`database/produccion/roles_minimo_privilegio.sql`): no puede crear ni borrar tablas, ni modificar `auditoria` o `historial_cita`.
- Sin credenciales en el código: todo por variables de entorno (ver [GUIA_DESPLIEGUE.md](GUIA_DESPLIEGUE.md)).

### 4.8 Observaciones y riesgos pendientes

| Observación | Riesgo | Estado |
|---|---|---|
| El límite de intentos es por correo y en memoria. | Bajo: permite bloquear temporalmente una cuenta ajena; no protege frente a muchas IP probando muchos correos. | Documentado. Mitigación: límite por IP en el proxy. |
| El envío de recordatorios por correo no se probó contra un servidor SMTP real. | Bajo: se verificó con pruebas unitarias (`NotificadorCorreoTest`), no con un buzón real. | Antes de activarlo en producción, probar con el SMTP definitivo. |
| El primer administrador se crea por SQL. | Bajo: paso manual único del despliegue. | Documentado en la guía de despliegue. |
| Los datos demo usan la clave pública `Demo1234!`. | Alto si se cargan en producción. | La guía de despliegue indica no cargarlos. |
| No hay recuperación de contraseña por el propio usuario. | Bajo: la restablece el administrador desde Usuarios. | Aceptado para esta entrega. |

## 5. Cómo obtener las evidencias

| Evidencia | Pasos |
|---|---|
| Resultado de pruebas | Ejecuta `.\mvnw.cmd verify -Pintegracion` y captura las líneas `Tests run: 208…`, `Tests run: 43…` y `BUILD SUCCESS`. |
| Cobertura | Abre `target\site\jacoco\index.html` en el navegador. |
| RBAC | Entra como `psicologo1@demo.mentenova.local` (clave `Demo1234!`) y abre `http://localhost:8080/mentenova/reportes/ingresos`: página 403. Repite con `recepcion@demo.mentenova.local` en `/admin/auditoria`. |
| Login genérico | Prueba un correo inexistente y luego una clave errónea: mismo mensaje. Muestra después `logs\mentenova-seguridad.log`, donde sí figura cada intento. |
| Gestión de usuarios | Como administrador: **Usuarios > Nuevo usuario**, crea una recepcionista, inicia sesión con ella; luego desactívala y muestra que ya no entra. En **Auditoría** filtra la entidad `usuario`: aparece el alta sin la contraseña. |
| Bloqueo por intentos | Falla 5 veces el login de `recepcion@demo.mentenova.local` y luego usa la clave correcta: sigue sin entrar. En **Usuarios** aparece "Bloqueado"; pulsa **Quitar bloqueo**. Muestra la línea `Cuenta bloqueada temporalmente` del log de seguridad. |
| Registro sin fuga | Regístrate con un correo nuevo y luego con `admin@demo.mentenova.local`: mismo mensaje en ambos casos. |
| CSRF | En el navegador (F12 → Elements) borra el campo oculto `_csrf` de un formulario y envíalo: 403. |
| BCrypt | `SELECT correo, left(password_hash, 7) FROM usuario;` muestra `$2a$10$` en todos. |
| Inyección SQL | Busca `' OR 1=1; DROP TABLE paciente; --` en Pacientes: sin resultados y sin error. |
| RN01 por trigger | En pgAdmin, inserta una cita solapada con otra pendiente del mismo psicólogo: error cuyo mensaje indica que la cita se solapa. |
