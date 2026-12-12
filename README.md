# MenteNova - Sistema de Gestión de Citas

[![CI](https://github.com/Ciiniito/MenteNova/actions/workflows/ci.yml/badge.svg)](https://github.com/Ciiniito/MenteNova/actions/workflows/ci.yml)

Sistema web de gestión administrativa de citas para el Centro Psicológico MenteNova (Curso Integrador I).
No guarda datos clínicos: solo agenda, pagos y trazabilidad.

## Stack tecnológico

| Capa | Tecnología |
|------|------------|
| Backend | Java 17, Spring Boot 4.1.3, Spring MVC |
| Seguridad | Spring Security (login por formulario, BCrypt, roles, CSRF) |
| Vistas | Thymeleaf + Bootstrap 5.3 |
| Persistencia | Spring Data JPA / Hibernate y `NamedParameterJdbcTemplate` |
| Base de datos | PostgreSQL 15 o superior |
| Monitoreo | Spring Boot Actuator, Micrometer, Logback |
| Pruebas | JUnit 5, Mockito, MockMvc, JaCoCo |

## Módulos

| Módulo | Ruta | Roles |
|---|---|---|
| Dashboard | `/dashboard` | Administrador, Recepcionista |
| Agenda (día y semana, registro de asistencia) | `/agenda` | Administrador, Recepcionista, Psicólogo (solo la suya) |
| Citas (crear, confirmar, reprogramar, cancelar, historial) | `/citas` | Administrador, Recepcionista |
| Pagos (registrar, cobrar, anular) | `/pagos` | Administrador, Recepcionista (anular: Administrador) |
| Pacientes | `/pacientes` | Administrador, Recepcionista |
| Psicólogos, especialidades, disponibilidad y excepciones | `/psicologos` | Administrador (consulta: Recepcionista) |
| Reportes (citas, inasistencias, ingresos) | `/reportes` | Administrador, Recepcionista (ingresos: Administrador) |
| Usuarios, roles y permisos | `/admin/usuarios`, `/admin/roles` | Administrador |
| Monitoreo y tareas programadas | `/admin/sistema` | Administrador |
| Auditoría | `/admin/auditoria` | Administrador |
| Portal del paciente | `/mis-citas` | Paciente |

## Requisitos

- JDK 17 o superior (o solo Docker: ver más abajo).
- PostgreSQL 15 o superior.
- Maven no hace falta: el proyecto incluye el *wrapper* (`mvnw.cmd` / `mvnw`).

## Puesta en marcha local (Windows)

```powershell
# 1. Crea la base, el usuario de la aplicación, las tablas y los datos demo
.\database\actualizar_base_local.ps1 -ClavePostgres <clave del usuario postgres>

# 2. Compila y ejecuta
.\mvnw.cmd clean package -DskipTests
java -jar target\mentenova-1.0.0.jar
```

Abre `http://localhost:8080/mentenova/login`.

## Puesta en marcha con Docker

Solo requiere Docker. Levanta la aplicación, PostgreSQL con los datos demo y Caddy como proxy HTTPS:

```powershell
Copy-Item .env.example .env        # completa POSTGRES_PASSWORD, DB_OWNER_PASSWORD y DB_PASSWORD
docker compose up -d --build
```

Abre `https://localhost/mentenova/login`.

Detalles en [Docs/GUIA_DESPLIEGUE.md](Docs/GUIA_DESPLIEGUE.md#7-despliegue-con-docker-compose).

### Usuarios de demostración (clave `Demo1234!`)

| Correo | Rol |
|---|---|
| `admin@demo.mentenova.local` | Administrador |
| `recepcion@demo.mentenova.local` | Recepcionista |
| `psicologo1@demo.mentenova.local` … `psicologo4@` | Psicólogo |
| `paciente@demo.mentenova.local` | Paciente |

Solo para desarrollo: no cargues los datos demo en producción.

## Pruebas

```powershell
.\mvnw.cmd test                      # 213 pruebas unitarias y de capa web
.\database\actualizar_base_local.ps1 -BaseDatos mentenova_test -ClavePostgres <clave>   # una sola vez
.\mvnw.cmd verify -Pintegracion      # + 43 pruebas de integración con PostgreSQL y cobertura JaCoCo
```

## Configuración

Todo se configura con variables de entorno (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `APP_TIMEZONE`, …).
Sin variables se usan los valores de desarrollo local. Plantilla: [.env.example](.env.example).

## Documentación

| Documento | Contenido |
|---|---|
| [Docs/GUIA_DESPLIEGUE.md](Docs/GUIA_DESPLIEGUE.md) | Compilación, scripts SQL, usuario de mínimo privilegio, variables de entorno, arranque |
| [Docs/REPORTE_PRUEBAS_Y_SEGURIDAD.md](Docs/REPORTE_PRUEBAS_Y_SEGURIDAD.md) | Resultados de pruebas y verificación de seguridad |
| [Docs/PLAN_MONITOREO.md](Docs/PLAN_MONITOREO.md) | Logs, métricas, alertas y umbrales |
| [Docs/MANUAL_MANTENIMIENTO.md](Docs/MANUAL_MANTENIMIENTO.md) | Tareas programadas, backups, restauración, problemas frecuentes |
| [Docs/API_DISPONIBILIDAD.md](Docs/API_DISPONIBILIDAD.md) | Contrato del módulo de disponibilidad |
| [database/README.md](database/README.md) | Scripts de base de datos |
| [scripts/README.md](scripts/README.md) | Scripts de backup y restauración |

## Estructura

```
MenteNova/
├── pom.xml, mvnw, mvnw.cmd
├── database/            esquema, cambios numerados, datos demo, permisos de producción
├── scripts/             backup, restauración y programación
├── Docs/                documentación
└── src/
    ├── main/java/com/mentenova/
    │   ├── controller/  pantallas y API
    │   ├── service/     reglas de negocio
    │   ├── repository/  consultas JPA y SQL
    │   ├── security/    configuración de acceso y eventos de seguridad
    │   ├── monitoreo/   métricas, salud y registro de peticiones
    │   ├── tareas/      tareas programadas
    │   └── dto/, entity/, config/, util/
    ├── main/resources/  plantillas, estáticos, application*.properties, logback-spring.xml
    └── test/            pruebas unitarias (*Test) y de integración (*IT)
```

## Créditos

Proyecto académico - Universidad Tecnológica del Perú, Curso Integrador I.
Equipo: Piero Nicolas Quispe Pozo, Jeanpaul Cordova Gallardo, Luis Enrique Ramirez Pardo, Estefani Michell Salazar Mejia, Christian Raphael Neyra Barrios.
