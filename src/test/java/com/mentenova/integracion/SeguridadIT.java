package com.mentenova.integracion;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("it")
@Transactional
class SeguridadIT {

    private static final String ADMIN = "admin@demo.mentenova.local";
    private static final String RECEPCION = "recepcion@demo.mentenova.local";
    private static final String CLAVE = "Demo1234!";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void loginCorrectoContraLaBase() throws Exception {
        mvc.perform(formLogin("/authenticate").userParameter("correo").user(ADMIN).password(CLAVE))
                .andExpect(redirectedUrl("/dashboard"));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM auditoria a JOIN usuario u ON u.id_usuario = a.id_usuario
                 WHERE a.accion = 'LOGIN' AND u.correo = ? AND a.fecha_evento > now() - interval '1 minute'
                """, Integer.class, ADMIN)).isGreaterThanOrEqualTo(1);
    }

    @ParameterizedTest(name = "login rechazado: {0}")
    @ValueSource(strings = {
            "admin@demo.mentenova.local|clave-equivocada",
            "noexiste@demo.mentenova.local|Demo1234!",
            "sistema@mentenova.local|Demo1234!",
            "' OR '1'='1' --|Demo1234!",
            "admin@demo.mentenova.local|' OR '1'='1"
    })
    void elLoginFallidoRespondeSiempreIgual(String caso) throws Exception {
        String[] partes = caso.split("\\|");

        mvc.perform(formLogin("/authenticate").userParameter("correo").user(partes[0]).password(partes[1]))
                .andExpect(redirectedUrl("/login?error=true"));
    }

    @Test
    void todasLasContrasenasEstanGuardadasComoHashBcrypt() {
        Integer sinHash = jdbc.queryForObject("""
                SELECT count(*) FROM usuario
                 WHERE activo AND password_hash !~ '^\\$2[aby]\\$[0-9]{2}\\$[./A-Za-z0-9]{53}$'
                """, Integer.class);

        assertThat(sinHash).isZero();
        assertThat(jdbc.queryForObject("SELECT activo FROM usuario WHERE correo = 'sistema@mentenova.local'",
                Boolean.class)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/pacientes?q=' OR 1=1; DROP TABLE paciente; --",
            "/citas?paciente='; DELETE FROM cita; --&estado=' OR '1'='1",
            "/pagos?paciente=%' UNION SELECT password_hash FROM usuario --&estado=x' OR 'a'='a",
            "/admin/auditoria?entidad=cita'; DROP TABLE auditoria; --&accion=LOGIN' OR '1'='1"
    })
    void losFiltrosDeBusquedaTratanElTextoComoDatoNoComoSql(String ruta) throws Exception {
        Integer pacientes = jdbc.queryForObject("SELECT count(*) FROM paciente", Integer.class);
        Integer citas = jdbc.queryForObject("SELECT count(*) FROM cita", Integer.class);

        MvcResult resultado = mvc.perform(get(ruta).with(user(ADMIN).roles("ADMINISTRADOR")))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(resultado.getResponse().getContentAsString()).doesNotContain("$2a$10$");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM paciente", Integer.class)).isEqualTo(pacientes);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cita", Integer.class)).isEqualTo(citas);
    }

    @Test
    void unRecursoInexistenteNoMuestraDetallesInternos() throws Exception {
        MvcResult resultado = mvc.perform(get("/citas/999999999").with(user(ADMIN).roles("ADMINISTRADOR")))
                .andExpect(status().isNotFound())
                .andReturn();

        assertThat(resultado.getResponse().getContentAsString())
                .doesNotContain("Exception").doesNotContain("at com.mentenova").doesNotContain("SELECT ");
    }

    @Test
    void healthEsPublicoPeroSinDetalles() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    @Test
    void elAdministradorVeLaSaludDeLaBaseDeDatosYLasTareas() throws Exception {
        mvc.perform(get("/actuator/health").with(httpBasic(ADMIN, CLAVE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.db.details.database").value("PostgreSQL"))
                .andExpect(jsonPath("$.components.diskSpace.status").value("UP"))
                .andExpect(jsonPath("$.components.tareas.status").value("UP"));
    }

    @Test
    void lasMetricasExigenAdministrador() throws Exception {
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/info")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/metrics").with(httpBasic(RECEPCION, CLAVE))).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/metrics").with(httpBasic(ADMIN, "clave-equivocada")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/metrics/jvm.memory.used").with(httpBasic(ADMIN, CLAVE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.measurements[0].value").isNumber());
        mvc.perform(get("/actuator/metrics/hikaricp.connections.active").with(httpBasic(ADMIN, CLAVE)))
                .andExpect(status().isOk());
    }

    @Test
    void soloSeExponenLosEndpointsPrevistos() throws Exception {
        for (String endpoint : new String[] {"env", "beans", "heapdump", "shutdown", "loggers", "threaddump"}) {
            mvc.perform(get("/actuator/" + endpoint).with(httpBasic(ADMIN, CLAVE)))
                    .andExpect(status().isNotFound());
        }
    }

    @ParameterizedTest(name = "RNF05: {0} responde en menos de 2 s")
    @ValueSource(strings = {"/dashboard", "/agenda", "/citas", "/pagos", "/reportes", "/admin/sistema"})
    void lasPantallasPrincipalesRespondenEnMenosDeDosSegundos(String ruta) throws Exception {
        mvc.perform(get(ruta).with(user(ADMIN).roles("ADMINISTRADOR"))).andExpect(status().isOk());

        long inicio = System.nanoTime();
        mvc.perform(get(ruta).with(user(ADMIN).roles("ADMINISTRADOR"))).andExpect(status().isOk());
        long ms = (System.nanoTime() - inicio) / 1_000_000;

        assertThat(ms).as("tiempo de respuesta de %s en ms", ruta).isLessThan(2000);
    }
}
