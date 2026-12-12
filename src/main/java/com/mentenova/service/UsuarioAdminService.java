package com.mentenova.service;

import com.mentenova.dto.PaginaDTO;
import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.reporte.OpcionDTO;
import com.mentenova.dto.usuario.RolResumenDTO;
import com.mentenova.dto.usuario.UsuarioFilaDTO;
import com.mentenova.dto.usuario.UsuarioForm;
import com.mentenova.entity.Rol;
import com.mentenova.entity.Usuario;
import com.mentenova.repository.CitaConsultaRepository;
import com.mentenova.repository.RolRepository;
import com.mentenova.repository.UsuarioRepository;
import com.mentenova.security.IntentosLoginService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
@Transactional(readOnly = true)
@PreAuthorize("hasRole('ADMINISTRADOR')")
public class UsuarioAdminService {

    private static final Logger log = LoggerFactory.getLogger(UsuarioAdminService.class);

    public static final int TAMANO_PAGINA = 15;
    public static final String CORREO_SISTEMA = "sistema@mentenova.local";
    public static final List<String> ROLES = List.of(UsuarioSesionDTO.ADMINISTRADOR, UsuarioSesionDTO.RECEPCIONISTA,
            UsuarioSesionDTO.PSICOLOGO, UsuarioSesionDTO.PACIENTE);
    public static final List<String> ROLES_ASIGNABLES =
            List.of(UsuarioSesionDTO.ADMINISTRADOR, UsuarioSesionDTO.RECEPCIONISTA);
    public static final String ESTADO_ACTIVOS = "ACTIVOS";
    public static final String ESTADO_INACTIVOS = "INACTIVOS";
    public static final String ESTADO_TODOS = "TODOS";

    private static final Pattern CORREO = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern TELEFONO = Pattern.compile("^[0-9+()\\- ]{6,20}$");
    private static final Pattern LETRA = Pattern.compile("\\p{L}");
    private static final Pattern DIGITO = Pattern.compile("\\d");

    private final UsuarioRepository usuarios;
    private final RolRepository roles;
    private final CitaConsultaRepository auditoria;
    private final PasswordEncoder passwordEncoder;
    private final IntentosLoginService intentos;
    private final Clock reloj;

    public UsuarioAdminService(UsuarioRepository usuarios, RolRepository roles, CitaConsultaRepository auditoria,
                               PasswordEncoder passwordEncoder, IntentosLoginService intentos, Clock reloj) {
        this.usuarios = usuarios;
        this.roles = roles;
        this.auditoria = auditoria;
        this.passwordEncoder = passwordEncoder;
        this.intentos = intentos;
        this.reloj = reloj;
    }

    public PaginaDTO<UsuarioFilaDTO> buscar(UsuarioSesionDTO sesion, String texto, String rol, String estado,
                                            int pagina) {
        String patron = "%" + escaparLike(limpiar(texto) == null ? "" : limpiar(texto).toLowerCase(Locale.ROOT)) + "%";
        String rolFiltro = rolPermitido(rol, ROLES);
        String estadoFiltro = normalizarEstado(estado);
        Page<Usuario> resultado = usuarios.buscar(patron, rolFiltro == null ? "" : rolFiltro,
                ESTADO_TODOS.equals(estadoFiltro), ESTADO_ACTIVOS.equals(estadoFiltro), CORREO_SISTEMA,
                PageRequest.of(Math.max(0, pagina - 1), TAMANO_PAGINA, Sort.by("apellidos", "nombres", "id")));
        if (resultado.getTotalPages() > 0 && pagina > resultado.getTotalPages()) {
            return buscar(sesion, texto, rol, estado, resultado.getTotalPages());
        }
        return PaginaDTO.de(resultado.getContent().stream().map(u -> fila(sesion, u)).toList(),
                Math.max(1, pagina), TAMANO_PAGINA, resultado.getTotalElements());
    }

    public UsuarioFilaDTO fila(UsuarioSesionDTO sesion, Long id) {
        return fila(sesion, requerir(id));
    }

    public UsuarioForm formulario(Long id) {
        Usuario usuario = requerir(id);
        UsuarioForm form = new UsuarioForm();
        form.setNombres(usuario.getNombres());
        form.setApellidos(usuario.getApellidos());
        form.setCorreo(usuario.getCorreo());
        form.setTelefono(usuario.getTelefono());
        form.setRol(usuario.getRol().getNombre());
        return form;
    }

    public List<OpcionDTO> rolesAsignables() {
        return ROLES_ASIGNABLES.stream().map(r -> new OpcionDTO(r, etiquetaRol(r))).toList();
    }

    public List<OpcionDTO> rolesParaFiltro() {
        return ROLES.stream().map(r -> new OpcionDTO(r, etiquetaRol(r))).toList();
    }

    public List<RolResumenDTO> resumenRoles() {
        Map<String, long[]> conteos = new HashMap<>();
        for (Object[] fila : usuarios.contarPorRol(CORREO_SISTEMA)) {
            conteos.put((String) fila[0], new long[] {((Number) fila[1]).longValue(),
                    fila[2] == null ? 0 : ((Number) fila[2]).longValue()});
        }
        return roles.findAll(Sort.by("id")).stream().map(rol -> {
            long[] conteo = conteos.getOrDefault(rol.getNombre(), new long[] {0, 0});
            return new RolResumenDTO(rol.getNombre(), rol.getDescripcion(), Boolean.TRUE.equals(rol.getActivo()),
                    conteo[0], conteo[1], ROLES_ASIGNABLES.contains(rol.getNombre()));
        }).toList();
    }

    public static String normalizarEstado(String estado) {
        String valor = estado == null ? "" : estado.strip().toUpperCase(Locale.ROOT);
        return List.of(ESTADO_ACTIVOS, ESTADO_INACTIVOS, ESTADO_TODOS).contains(valor) ? valor : ESTADO_TODOS;
    }

    public static String etiquetaRol(String rol) {
        return switch (rol) {
            case UsuarioSesionDTO.ADMINISTRADOR -> "Administrador";
            case UsuarioSesionDTO.RECEPCIONISTA -> "Recepcionista";
            case UsuarioSesionDTO.PSICOLOGO -> "Psicólogo";
            case UsuarioSesionDTO.PACIENTE -> "Paciente";
            default -> rol;
        };
    }

    @Transactional
    public Long crear(UsuarioSesionDTO sesion, UsuarioForm form) {
        Map<String, String> errores = new LinkedHashMap<>();
        String nombres = validarNombre("nombres", form.getNombres(), 80, "Indica los nombres.", errores);
        String apellidos = validarNombre("apellidos", form.getApellidos(), 100, "Indica los apellidos.", errores);
        String correo = validarCorreo(form.getCorreo(), null, errores);
        String telefono = validarTelefono(form.getTelefono(), errores);
        String rol = rolPermitido(form.getRol(), ROLES_ASIGNABLES);
        if (rol == null) {
            errores.put("rol", "Selecciona el rol: administrador o recepcionista.");
        }
        validarClave(form.getPassword(), errores);
        if (!errores.isEmpty()) {
            throw new ValidacionUsuarioException(errores);
        }

        LocalDateTime ahora = LocalDateTime.now(reloj);
        Usuario usuario = new Usuario();
        usuario.setRol(rol(rol));
        usuario.setNombres(nombres);
        usuario.setApellidos(apellidos);
        usuario.setCorreo(correo);
        usuario.setTelefono(telefono);
        usuario.setPasswordHash(passwordEncoder.encode(form.getPassword()));
        usuario.setActivo(true);
        usuario.setFechaCreacion(ahora);
        usuario.setFechaActualizacion(ahora);
        auditoria.registrarUsuarioAuditoria(sesion.idUsuario());
        Long id = usuarios.saveAndFlush(usuario).getId();
        log.info("Usuario creado id={} rol={} por={}", id, rol, sesion.idUsuario());
        return id;
    }

    @Transactional
    public void actualizar(UsuarioSesionDTO sesion, Long id, UsuarioForm form) {
        Usuario usuario = requerir(id);
        String rolActual = usuario.getRol().getNombre();
        Map<String, String> errores = new LinkedHashMap<>();
        String nombres = validarNombre("nombres", form.getNombres(), 80, "Indica los nombres.", errores);
        String apellidos = validarNombre("apellidos", form.getApellidos(), 100, "Indica los apellidos.", errores);
        String correo = validarCorreo(form.getCorreo(), id, errores);
        String telefono = validarTelefono(form.getTelefono(), errores);

        String rolNuevo = rolActual;
        if (ROLES_ASIGNABLES.contains(rolActual)) {
            rolNuevo = rolPermitido(form.getRol(), ROLES_ASIGNABLES);
            if (rolNuevo == null) {
                errores.put("rol", "Selecciona el rol: administrador o recepcionista.");
            } else if (!rolNuevo.equals(rolActual)) {
                if (id.equals(sesion.idUsuario())) {
                    errores.put("rol", "No puedes cambiar tu propio rol. Pídeselo a otro administrador.");
                } else if (UsuarioSesionDTO.ADMINISTRADOR.equals(rolActual) && Boolean.TRUE.equals(usuario.getActivo())
                        && esUltimoAdministrador(id)) {
                    errores.put("rol", "Es el único administrador activo: asigna antes otro administrador.");
                }
            }
        }
        if (!errores.isEmpty()) {
            throw new ValidacionUsuarioException(errores);
        }

        usuario.setNombres(nombres);
        usuario.setApellidos(apellidos);
        usuario.setCorreo(correo);
        usuario.setTelefono(telefono);
        if (!rolNuevo.equals(rolActual)) {
            usuario.setRol(rol(rolNuevo));
            log.warn("Rol cambiado usuario={} {}->{} por={}", id, rolActual, rolNuevo, sesion.idUsuario());
        }
        usuario.setFechaActualizacion(LocalDateTime.now(reloj));
        auditoria.registrarUsuarioAuditoria(sesion.idUsuario());
        usuarios.saveAndFlush(usuario);
        log.info("Usuario actualizado id={} por={}", id, sesion.idUsuario());
    }

    @Transactional
    public void cambiarEstado(UsuarioSesionDTO sesion, Long id, boolean activo) {
        Usuario usuario = requerir(id);
        if (Boolean.TRUE.equals(usuario.getActivo()) == activo) {
            return;
        }
        if (!activo) {
            if (id.equals(sesion.idUsuario())) {
                throw rechazo("No puedes desactivar tu propia cuenta.");
            }
            if (UsuarioSesionDTO.ADMINISTRADOR.equals(usuario.getRol().getNombre()) && esUltimoAdministrador(id)) {
                throw rechazo("Es el único administrador activo: no se puede desactivar.");
            }
        }
        usuario.setActivo(activo);
        usuario.setFechaActualizacion(LocalDateTime.now(reloj));
        auditoria.registrarUsuarioAuditoria(sesion.idUsuario());
        usuarios.saveAndFlush(usuario);
        if (activo) {
            intentos.reiniciar(usuario.getCorreo());
        }
        log.warn("Usuario {} id={} por={}", activo ? "activado" : "desactivado", id, sesion.idUsuario());
    }

    @Transactional
    public void restablecerClave(UsuarioSesionDTO sesion, Long id, String nueva) {
        Usuario usuario = requerir(id);
        Map<String, String> errores = new LinkedHashMap<>();
        validarClave(nueva, errores);
        if (!errores.isEmpty()) {
            throw new ValidacionUsuarioException(errores);
        }
        usuario.setPasswordHash(passwordEncoder.encode(nueva));
        usuario.setFechaActualizacion(LocalDateTime.now(reloj));
        auditoria.registrarUsuarioAuditoria(sesion.idUsuario());
        usuarios.saveAndFlush(usuario);
        intentos.reiniciar(usuario.getCorreo());
        log.warn("Clave restablecida usuario={} por={}", id, sesion.idUsuario());
    }

    public void desbloquear(UsuarioSesionDTO sesion, Long id) {
        Usuario usuario = requerir(id);
        intentos.reiniciar(usuario.getCorreo());
        log.warn("Bloqueo de inicio de sesion retirado usuario={} por={}", id, sesion.idUsuario());
    }

    private UsuarioFilaDTO fila(UsuarioSesionDTO sesion, Usuario u) {
        String rol = u.getRol().getNombre();
        return new UsuarioFilaDTO(u.getId(), u.getNombres() + " " + u.getApellidos(), u.getCorreo(), u.getTelefono(),
                rol, Boolean.TRUE.equals(u.getActivo()), u.getFechaCreacion(), ROLES_ASIGNABLES.contains(rol),
                u.getId().equals(sesion.idUsuario()), intentos.estaBloqueado(u.getCorreo()));
    }

    private Usuario requerir(Long id) {
        return usuarios.findById(id)
                .filter(u -> !CORREO_SISTEMA.equalsIgnoreCase(u.getCorreo()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "El usuario no existe."));
    }

    private boolean esUltimoAdministrador(Long id) {
        return usuarios.countByRol_NombreAndActivoTrueAndIdNot(UsuarioSesionDTO.ADMINISTRADOR, id) == 0;
    }

    private Rol rol(String nombre) {
        return roles.findByNombre(nombre)
                .orElseThrow(() -> new IllegalStateException("Falta el rol " + nombre + " en la tabla rol."));
    }

    private static String validarNombre(String campo, String valor, int maximo, String mensajeVacio,
                                        Map<String, String> errores) {
        String limpio = limpiar(valor);
        if (limpio == null) {
            errores.put(campo, mensajeVacio);
        } else if (limpio.length() > maximo) {
            errores.put(campo, "No puede exceder " + maximo + " caracteres.");
        }
        return limpio;
    }

    private String validarCorreo(String valor, Long idPropio, Map<String, String> errores) {
        String limpio = limpiar(valor);
        if (limpio == null) {
            errores.put("correo", "Indica el correo.");
            return null;
        }
        String correo = limpio.toLowerCase(Locale.ROOT);
        if (correo.length() > 254 || !CORREO.matcher(correo).matches()) {
            errores.put("correo", "Ingresa un correo válido.");
        } else if (CORREO_SISTEMA.equals(correo) || (idPropio == null
                ? usuarios.existsByCorreoIgnoreCase(correo)
                : usuarios.existsByCorreoIgnoreCaseAndIdNot(correo, idPropio))) {
            errores.put("correo", "Ya existe un usuario con ese correo.");
        }
        return correo;
    }

    private static String validarTelefono(String valor, Map<String, String> errores) {
        String limpio = limpiar(valor);
        if (limpio != null && !TELEFONO.matcher(limpio).matches()) {
            errores.put("telefono", "Usa de 6 a 20 caracteres: números, espacios, + ( ) -.");
        }
        return limpio;
    }

    private static void validarClave(String clave, Map<String, String> errores) {
        if (clave == null || clave.isBlank()) {
            errores.put("password", "Indica la contraseña.");
        } else if (clave.length() < 8 || clave.length() > 72) {
            errores.put("password", "La contraseña debe tener entre 8 y 72 caracteres.");
        } else if (!LETRA.matcher(clave).find() || !DIGITO.matcher(clave).find()) {
            errores.put("password", "La contraseña debe combinar letras y números.");
        }
    }

    private static String rolPermitido(String valor, List<String> permitidos) {
        String limpio = limpiar(valor);
        if (limpio == null) {
            return null;
        }
        String normalizado = limpio.toUpperCase(Locale.ROOT);
        return permitidos.contains(normalizado) ? normalizado : null;
    }

    private static String escaparLike(String texto) {
        return texto.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static ValidacionUsuarioException rechazo(String mensaje) {
        return new ValidacionUsuarioException(Map.of(ValidacionUsuarioException.GENERAL, mensaje));
    }

    private static String limpiar(String texto) {
        if (texto == null) {
            return null;
        }
        String limpio = texto.strip();
        return limpio.isEmpty() ? null : limpio;
    }
}
