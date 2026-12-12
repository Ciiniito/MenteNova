package com.mentenova.integracion;

import com.mentenova.security.IntentosLoginService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("it")
@Transactional
class UsuariosIT {

    private static final String ADMIN = "admin@demo.mentenova.local";
    private static final String RECEPCION = "recepcion@demo.mentenova.local";
    private static final String NUEVO = "nueva.recepcion@prueba.mentenova.local";
    private static final String CLAVE = "Demo1234!";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private IntentosLoginService intentos;

    @AfterEach
    void quitarBloqueos() {
        intentos.reiniciar(RECEPCION);
        intentos.reiniciar(NUEVO);
        intentos.reiniciar("noexiste@prueba.mentenova.local");
    }

    @Test
    void lasPantallasDeUsuariosYRolesCarganParaElAdministrador() throws Exception {
        mvc.perform(get("/admin/usuarios").with(admin()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(RECEPCION)))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("sistema@mentenova.local"))));
        mvc.perform(get("/admin/usuarios?q=recepcion&rol=RECEPCIONISTA&estado=ACTIVOS").with(admin()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(RECEPCION)));
        mvc.perform(get("/admin/usuarios?q=100%_'; DROP TABLE usuario; --").with(admin())).andExpect(status().isOk());
        mvc.perform(get("/admin/usuarios/nuevo").with(admin())).andExpect(status().isOk());
        mvc.perform(get("/admin/usuarios/{id}/editar", id(RECEPCION)).with(admin())).andExpect(status().isOk());
        mvc.perform(get("/admin/roles").with(admin()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Permisos por rol")));
    }

    @Test
    void soloElAdministradorGestionaUsuarios() throws Exception {
        mvc.perform(get("/admin/usuarios").with(user(RECEPCION).roles("RECEPCIONISTA"))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/roles").with(user(RECEPCION).roles("RECEPCIONISTA"))).andExpect(status().isForbidden());
        mvc.perform(post("/admin/usuarios").with(csrf()).with(user(RECEPCION).roles("RECEPCIONISTA"))
                        .param("correo", NUEVO).param("rol", "ADMINISTRADOR"))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE correo = ?", Integer.class, NUEVO)).isZero();
    }

    @Test
    void altaDePersonal_laCuentaNuevaPuedeIniciarSesionYQuedaAuditadaSinLaClave() throws Exception {
        mvc.perform(post("/admin/usuarios").with(csrf()).with(admin())
                        .param("nombres", "Carla").param("apellidos", "Vega Ruiz").param("correo", NUEVO)
                        .param("telefono", "987 654 321").param("rol", "RECEPCIONISTA").param("password", "Clave1234"))
                .andExpect(redirectedUrl("/admin/usuarios"));

        Long nuevo = id(NUEVO);
        assertThat(jdbc.queryForObject("""
                SELECT r.nombre || '/' || u.activo || '/' || left(u.password_hash, 7)
                  FROM usuario u JOIN rol r ON r.id_rol = u.id_rol WHERE u.id_usuario = ?
                """, String.class, nuevo)).isEqualTo("RECEPCIONISTA/true/$2a$10$");
        assertThat(jdbc.queryForObject("""
                SELECT (a.id_usuario = ?) || '/' || jsonb_exists(a.valor_nuevo, 'password_hash') || '/' || (a.valor_nuevo ->> 'correo')
                  FROM auditoria a WHERE a.entidad = 'usuario' AND a.id_entidad = ? AND a.accion = 'INSERT'
                """, String.class, id(ADMIN), nuevo))
                .isEqualTo("true/false/" + NUEVO);

        mvc.perform(formLogin("/authenticate").userParameter("correo").user(NUEVO).password("Clave1234"))
                .andExpect(redirectedUrl("/dashboard"));
    }

    @Test
    void desactivarImpideElIngresoYRestablecerLaClaveLaCambia() throws Exception {
        Long recepcion = id(RECEPCION);

        mvc.perform(post("/admin/usuarios/{id}/estado", recepcion).with(csrf()).with(admin()).param("activo", "false"))
                .andExpect(redirectedUrl("/admin/usuarios"));
        mvc.perform(formLogin("/authenticate").userParameter("correo").user(RECEPCION).password(CLAVE))
                .andExpect(redirectedUrl("/login?error=true"));

        mvc.perform(post("/admin/usuarios/{id}/estado", recepcion).with(csrf()).with(admin()).param("activo", "true"));
        mvc.perform(post("/admin/usuarios/{id}/clave", recepcion).with(csrf()).with(admin()).param("password", "OtraClave2026"))
                .andExpect(redirectedUrl("/admin/usuarios"));

        mvc.perform(formLogin("/authenticate").userParameter("correo").user(RECEPCION).password(CLAVE))
                .andExpect(redirectedUrl("/login?error=true"));
        mvc.perform(formLogin("/authenticate").userParameter("correo").user(RECEPCION).password("OtraClave2026"))
                .andExpect(redirectedUrl("/dashboard"));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM auditoria
                 WHERE entidad = 'usuario' AND id_entidad = ? AND accion = 'UPDATE'
                   AND valor_nuevo ->> 'clave_cambiada' = 'true' AND valor_nuevo::text NOT LIKE '%$2a$%'
                """, Integer.class, recepcion)).isEqualTo(1);
    }

    @Test
    void elAdministradorNoPuedeDesactivarseNiQuedarseSinAdministradores() throws Exception {
        mvc.perform(post("/admin/usuarios/{id}/estado", id(ADMIN)).with(csrf()).with(admin()).param("activo", "false"))
                .andExpect(flash().attribute("error", "No puedes desactivar tu propia cuenta."));

        assertThat(jdbc.queryForObject("SELECT activo FROM usuario WHERE correo = ?", Boolean.class, ADMIN)).isTrue();
    }

    @Test
    void cincoIntentosFallidosBloqueanLaCuentaAunqueLuegoLaClaveSeaCorrecta() throws Exception {
        for (int i = 0; i < 5; i++) {
            mvc.perform(formLogin("/authenticate").userParameter("correo").user(RECEPCION).password("incorrecta" + i))
                    .andExpect(redirectedUrl("/login?error=true"));
        }

        mvc.perform(formLogin("/authenticate").userParameter("correo").user(RECEPCION).password(CLAVE))
                .andExpect(redirectedUrl("/login?error=true"));
        assertThat(intentos.estaBloqueado(RECEPCION)).isTrue();

        mvc.perform(post("/admin/usuarios/{id}/desbloquear", id(RECEPCION)).with(csrf()).with(admin()))
                .andExpect(redirectedUrl("/admin/usuarios"));
        mvc.perform(formLogin("/authenticate").userParameter("correo").user(RECEPCION).password(CLAVE))
                .andExpect(redirectedUrl("/dashboard"));
    }

    @Test
    void elBloqueoTambienAplicaACorreosInexistentesSinRevelarNada() throws Exception {
        for (int i = 0; i < 6; i++) {
            mvc.perform(formLogin("/authenticate").userParameter("correo").user("noexiste@prueba.mentenova.local")
                            .password("cualquiera" + i))
                    .andExpect(redirectedUrl("/login?error=true"));
        }
    }

    @Test
    void elRegistroRespondeIgualConUnCorreoNuevoYConUnoYaRegistrado() throws Exception {
        String esperado = "Solicitud recibida. Si el correo no tenía una cuenta, ya puede iniciar sesión. "
                + "Si ya estaba registrado, use su contraseña habitual o contacte al administrador.";

        mvc.perform(post("/registro").with(csrf()).param("nombres", "Carla").param("apellidos", "Vega")
                        .param("correo", NUEVO).param("password", "Clave1234"))
                .andExpect(redirectedUrl("/login")).andExpect(flash().attribute("exito", esperado));
        mvc.perform(post("/registro").with(csrf()).param("nombres", "Otra").param("apellidos", "Persona")
                        .param("correo", ADMIN).param("password", "Clave1234"))
                .andExpect(redirectedUrl("/login")).andExpect(flash().attribute("exito", esperado));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM usuario WHERE lower(correo) = ?", Integer.class, ADMIN)).isEqualTo(1);
        mvc.perform(formLogin("/authenticate").userParameter("correo").user(ADMIN).password(CLAVE))
                .andExpect(redirectedUrl("/dashboard"));
    }

    private static RequestPostProcessor admin() {
        return user(ADMIN).roles("ADMINISTRADOR");
    }

    private Long id(String correo) {
        return jdbc.queryForObject("SELECT id_usuario FROM usuario WHERE correo = ?", Long.class, correo);
    }
}
