package com.mentenova.service;

import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.usuario.UsuarioForm;
import com.mentenova.entity.Rol;
import com.mentenova.entity.Usuario;
import com.mentenova.repository.CitaConsultaRepository;
import com.mentenova.repository.RolRepository;
import com.mentenova.repository.UsuarioRepository;
import com.mentenova.security.IntentosLoginService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UsuarioAdminServiceTest {

    private static final UsuarioSesionDTO ADMIN =
            new UsuarioSesionDTO(1L, "Ana", "Ana Torres", "AT", "ADMINISTRADOR", "Administrador");

    @Mock
    private UsuarioRepository usuarios;

    @Mock
    private RolRepository roles;

    @Mock
    private CitaConsultaRepository auditoria;

    @Mock
    private IntentosLoginService intentos;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private UsuarioAdminService servicio;

    @BeforeEach
    void crearServicio() {
        Clock reloj = Clock.fixed(Instant.parse("2026-11-15T15:00:00Z"), ZoneId.of("America/Lima"));
        servicio = new UsuarioAdminService(usuarios, roles, auditoria, passwordEncoder, intentos, reloj);
        for (String nombre : UsuarioAdminService.ROLES) {
            lenient().when(roles.findByNombre(nombre)).thenReturn(Optional.of(rol(nombre)));
        }
        lenient().when(usuarios.saveAndFlush(any(Usuario.class))).thenAnswer(invocacion -> {
            Usuario usuario = invocacion.getArgument(0);
            if (usuario.getId() == null) {
                usuario.setId(50L);
            }
            return usuario;
        });
    }

    @Test
    void creaUnaRecepcionistaConLaClaveCifradaYQuedaAuditado() {
        Long id = servicio.crear(ADMIN, form("  Rosa ", "Huamán Quispe", "Rosa.Huaman@Demo.pe", "RECEPCIONISTA",
                "Clave1234"));

        assertThat(id).isEqualTo(50L);
        Usuario guardado = guardado();
        assertThat(guardado.getNombres()).isEqualTo("Rosa");
        assertThat(guardado.getCorreo()).isEqualTo("rosa.huaman@demo.pe");
        assertThat(guardado.getRol().getNombre()).isEqualTo("RECEPCIONISTA");
        assertThat(guardado.getActivo()).isTrue();
        assertThat(guardado.getPasswordHash()).startsWith("$2a$").doesNotContain("Clave1234");
        assertThat(passwordEncoder.matches("Clave1234", guardado.getPasswordHash())).isTrue();
        verify(auditoria).registrarUsuarioAuditoria(1L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PSICOLOGO", "PACIENTE", "SUPERUSUARIO", ""})
    void desdeEstaPantallaSoloSeCreaPersonalAdministrativo(String rol) {
        assertThatThrownBy(() -> servicio.crear(ADMIN, form("Luis", "Ramos", "luis@demo.pe", rol, "Clave1234")))
                .isInstanceOfSatisfying(ValidacionUsuarioException.class, e ->
                        assertThat(e.getErrores()).containsKey("rol"));
        verify(usuarios, never()).saveAndFlush(any());
    }

    @Test
    void rechazaUnCorreoRepetidoOInvalido() {
        when(usuarios.existsByCorreoIgnoreCase("rosa@demo.pe")).thenReturn(true);

        assertThatThrownBy(() -> servicio.crear(ADMIN, form("Rosa", "Huamán", "rosa@demo.pe", "RECEPCIONISTA", "Clave1234")))
                .isInstanceOfSatisfying(ValidacionUsuarioException.class, e ->
                        assertThat(e.getErrores()).containsEntry("correo", "Ya existe un usuario con ese correo."));
        assertThatThrownBy(() -> servicio.crear(ADMIN, form("Rosa", "Huamán", "no-es-correo", "RECEPCIONISTA", "Clave1234")))
                .isInstanceOfSatisfying(ValidacionUsuarioException.class, e ->
                        assertThat(e.getErrores()).containsEntry("correo", "Ingresa un correo válido."));
    }

    @ParameterizedTest
    @ValueSource(strings = {"corta1", "sololetras", "12345678", ""})
    void exigeUnaContrasenaDeOchoCaracteresConLetrasYNumeros(String clave) {
        assertThatThrownBy(() -> servicio.crear(ADMIN, form("Rosa", "Huamán", "rosa@demo.pe", "RECEPCIONISTA", clave)))
                .isInstanceOfSatisfying(ValidacionUsuarioException.class, e ->
                        assertThat(e.getErrores()).containsKey("password"));
    }

    @Test
    void cambiaElRolDeUnaRecepcionistaAAdministrador() {
        existe(usuario(7L, "rosa@demo.pe", "RECEPCIONISTA", true));

        servicio.actualizar(ADMIN, 7L, form("Rosa", "Huamán", "rosa@demo.pe", "ADMINISTRADOR", null));

        assertThat(guardado().getRol().getNombre()).isEqualTo("ADMINISTRADOR");
    }

    @Test
    void nadieCambiaSuPropioRol() {
        existe(usuario(1L, "ana@demo.pe", "ADMINISTRADOR", true));

        assertThatThrownBy(() -> servicio.actualizar(ADMIN, 1L, form("Ana", "Torres", "ana@demo.pe", "RECEPCIONISTA", null)))
                .isInstanceOfSatisfying(ValidacionUsuarioException.class, e ->
                        assertThat(e.getErrores()).containsKey("rol"));
        verify(usuarios, never()).saveAndFlush(any());
    }

    @Test
    void noSeQuitaElRolAlUltimoAdministradorActivo() {
        existe(usuario(9L, "otro.admin@demo.pe", "ADMINISTRADOR", true));
        when(usuarios.countByRol_NombreAndActivoTrueAndIdNot("ADMINISTRADOR", 9L)).thenReturn(0L);

        assertThatThrownBy(() -> servicio.actualizar(ADMIN, 9L, form("Otro", "Admin", "otro.admin@demo.pe", "RECEPCIONISTA", null)))
                .isInstanceOfSatisfying(ValidacionUsuarioException.class, e ->
                        assertThat(e.getErrores()).containsKey("rol"));
    }

    @Test
    void elRolDeUnPsicologoOPacienteNoSeTocaDesdeAqui() {
        existe(usuario(8L, "diego@demo.pe", "PSICOLOGO", true));

        servicio.actualizar(ADMIN, 8L, form("Diego", "Ramos Chávez", "diego@demo.pe", "ADMINISTRADOR", null));

        Usuario guardado = guardado();
        assertThat(guardado.getRol().getNombre()).isEqualTo("PSICOLOGO");
        assertThat(guardado.getApellidos()).isEqualTo("Ramos Chávez");
    }

    @Test
    void desactivaYReactivaUnaCuenta() {
        Usuario rosa = usuario(7L, "rosa@demo.pe", "RECEPCIONISTA", true);
        existe(rosa);

        servicio.cambiarEstado(ADMIN, 7L, false);
        assertThat(rosa.getActivo()).isFalse();

        servicio.cambiarEstado(ADMIN, 7L, true);
        assertThat(rosa.getActivo()).isTrue();
        verify(intentos).reiniciar("rosa@demo.pe");
    }

    @Test
    void nadieSeDesactivaASiMismo() {
        existe(usuario(1L, "ana@demo.pe", "ADMINISTRADOR", true));

        assertThatThrownBy(() -> servicio.cambiarEstado(ADMIN, 1L, false))
                .isInstanceOfSatisfying(ValidacionUsuarioException.class, e ->
                        assertThat(e.mensaje()).isEqualTo("No puedes desactivar tu propia cuenta."));
    }

    @Test
    void noSeDesactivaAlUltimoAdministradorActivo() {
        existe(usuario(9L, "otro.admin@demo.pe", "ADMINISTRADOR", true));
        when(usuarios.countByRol_NombreAndActivoTrueAndIdNot("ADMINISTRADOR", 9L)).thenReturn(0L);

        assertThatThrownBy(() -> servicio.cambiarEstado(ADMIN, 9L, false))
                .isInstanceOf(ValidacionUsuarioException.class);
        verify(usuarios, never()).saveAndFlush(any());
    }

    @Test
    void restablecerLaClaveGuardaUnHashNuevoYQuitaElBloqueo() {
        Usuario rosa = usuario(7L, "rosa@demo.pe", "RECEPCIONISTA", true);
        String hashAnterior = rosa.getPasswordHash();
        existe(rosa);

        servicio.restablecerClave(ADMIN, 7L, "NuevaClave2026");

        assertThat(rosa.getPasswordHash()).isNotEqualTo(hashAnterior);
        assertThat(passwordEncoder.matches("NuevaClave2026", rosa.getPasswordHash())).isTrue();
        verify(intentos).reiniciar("rosa@demo.pe");
        verify(auditoria).registrarUsuarioAuditoria(1L);
    }

    @Test
    void laCuentaTecnicaDelSistemaNoSePuedeGestionar() {
        when(usuarios.findById(99L)).thenReturn(Optional.of(
                usuario(99L, UsuarioAdminService.CORREO_SISTEMA, "ADMINISTRADOR", false)));

        assertThatThrownBy(() -> servicio.cambiarEstado(ADMIN, 99L, true)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> servicio.restablecerClave(ADMIN, 99L, "Clave1234"))
                .isInstanceOf(ResponseStatusException.class);
    }

    private void existe(Usuario usuario) {
        when(usuarios.findById(usuario.getId())).thenReturn(Optional.of(usuario));
    }

    private Usuario guardado() {
        ArgumentCaptor<Usuario> captor = ArgumentCaptor.forClass(Usuario.class);
        verify(usuarios).saveAndFlush(captor.capture());
        return captor.getValue();
    }

    private static Rol rol(String nombre) {
        Rol rol = new Rol();
        rol.setNombre(nombre);
        rol.setActivo(true);
        return rol;
    }

    private static Usuario usuario(Long id, String correo, String rol, boolean activo) {
        Usuario usuario = new Usuario();
        usuario.setId(id);
        usuario.setNombres("Nombre");
        usuario.setApellidos("Apellido");
        usuario.setCorreo(correo);
        usuario.setRol(rol(rol));
        usuario.setActivo(activo);
        usuario.setPasswordHash("$2a$10$hashanterior");
        return usuario;
    }

    private static UsuarioForm form(String nombres, String apellidos, String correo, String rol, String password) {
        UsuarioForm form = new UsuarioForm();
        form.setNombres(nombres);
        form.setApellidos(apellidos);
        form.setCorreo(correo);
        form.setRol(rol);
        form.setPassword(password);
        return form;
    }
}
