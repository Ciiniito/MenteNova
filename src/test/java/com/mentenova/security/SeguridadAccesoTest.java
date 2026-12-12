package com.mentenova.security;

import com.mentenova.config.ZonaHorariaConfig;
import com.mentenova.controller.PagoController;
import com.mentenova.dto.PaginaDTO;
import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.pago.FiltroPagoDTO;
import com.mentenova.dto.pago.PagoFilaDTO;
import com.mentenova.dto.pago.TotalesPagoDTO;
import com.mentenova.dto.reporte.OpcionDTO;
import com.mentenova.service.PagoService;
import com.mentenova.service.UsuarioSesionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PagoController.class)
@Import({SecurityConfig.class, MethodSecurityConfig.class, ZonaHorariaConfig.class})
class SeguridadAccesoTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private PagoService pagoService;

    @MockitoBean
    private UsuarioSesionService usuarioSesionService;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @ParameterizedTest(name = "{0} no puede abrir {1}")
    @CsvSource({
            "PSICOLOGO, /reportes/ingresos",
            "PSICOLOGO, /api/reportes/ingresos",
            "PSICOLOGO, /reportes",
            "PSICOLOGO, /citas",
            "PSICOLOGO, /citas/600",
            "PSICOLOGO, /pagos",
            "PSICOLOGO, /dashboard",
            "PSICOLOGO, /psicologos/2/disponibilidad",
            "PSICOLOGO, /admin/sistema",
            "RECEPCIONISTA, /reportes/ingresos",
            "RECEPCIONISTA, /admin/usuarios",
            "RECEPCIONISTA, /admin/roles",
            "RECEPCIONISTA, /admin/auditoria",
            "RECEPCIONISTA, /admin/sistema",
            "RECEPCIONISTA, /actuator/metrics",
            "RECEPCIONISTA, /actuator/info",
            "PACIENTE, /citas",
            "PACIENTE, /agenda",
            "PACIENTE, /pagos",
            "PACIENTE, /reportes"
    })
    void accesoDenegadoPorRol(String rol, String ruta) throws Exception {
        mvc.perform(get(ruta).with(user("u@demo.pe").roles(rol)))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest(name = "{0} puede abrir {1}")
    @CsvSource({
            "ADMINISTRADOR, /reportes/ingresos",
            "ADMINISTRADOR, /admin/auditoria",
            "ADMINISTRADOR, /admin/sistema",
            "ADMINISTRADOR, /actuator/metrics",
            "ADMINISTRADOR, /citas",
            "RECEPCIONISTA, /citas",
            "RECEPCIONISTA, /reportes",
            "RECEPCIONISTA, /dashboard",
            "PSICOLOGO, /agenda",
            "PACIENTE, /mis-citas"
    })
    void accesoPermitidoPorRol(String rol, String ruta) throws Exception {
        MvcResult resultado = mvc.perform(get(ruta).with(user("u@demo.pe").roles(rol))).andReturn();

        assertThat(resultado.getResponse().getStatus()).isNotIn(401, 403);
        assertThat(resultado.getResponse().getRedirectedUrl()).isNull();
    }

    @Test
    @WithMockUser(roles = "RECEPCIONISTA")
    void laRecepcionistaAbreLaBandejaDePagos() throws Exception {
        FiltroPagoDTO filtro = new FiltroPagoDTO(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 15), null, null,
                null);
        when(usuarioSesionService.requerir(any())).thenReturn(
                new UsuarioSesionDTO(2L, "Rosa", "Rosa Huamán Quispe", "RH", "RECEPCIONISTA", "Recepcionista"));
        when(pagoService.filtro(any(), any(), any(), any(), any())).thenReturn(filtro);
        when(pagoService.medios()).thenReturn(List.of(new OpcionDTO("EFECTIVO", "efectivo")));
        when(pagoService.estados()).thenReturn(List.of(new OpcionDTO("PAGADO", "Pagado")));
        when(pagoService.totales(filtro)).thenReturn(
                new TotalesPagoDTO(new BigDecimal("150.00"), 1, BigDecimal.ZERO, 0, 0));
        when(pagoService.buscar(filtro, 1)).thenReturn(PaginaDTO.de(List.<PagoFilaDTO>of(), 1, 15, 0));

        mvc.perform(get("/pagos")).andExpect(status().isOk());
    }

    @Test
    void lasRespuestasLlevanUnaPoliticaCspQueNoPermiteCodigoEnLinea() throws Exception {
        MvcResult resultado = mvc.perform(get("/pagos")).andReturn();

        String csp = resultado.getResponse().getHeader("Content-Security-Policy");
        assertThat(csp)
                .contains("default-src 'self'", "script-src 'self' https://cdn.jsdelivr.net",
                        "object-src 'none'", "frame-ancestors 'none'", "form-action 'self'", "base-uri 'self'")
                .doesNotContain("unsafe-inline", "unsafe-eval");
    }

    @Test
    void lasRespuestasLimitanPermisosDelNavegadorYAislanElOrigen() throws Exception {
        MvcResult resultado = mvc.perform(get("/pagos")).andReturn();

        assertThat(resultado.getResponse().getHeader("Permissions-Policy"))
                .contains("camera=()", "microphone=()", "geolocation=()", "payment=()");
        assertThat(resultado.getResponse().getHeader("Cross-Origin-Opener-Policy")).isEqualTo("same-origin");
        assertThat(resultado.getResponse().getHeader("Cross-Origin-Resource-Policy")).isEqualTo("same-origin");
        assertThat(resultado.getResponse().getHeader("Cross-Origin-Embedder-Policy")).isEqualTo("require-corp");
    }

    @Test
    void sinSesionSeRedirigeAlLogin() throws Exception {
        // Spring Security 7 redirige con una ruta relativa ("/login"), no con una URL absoluta.
        mvc.perform(get("/pagos")).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/citas")).andExpect(redirectedUrl("/login"));
    }

    @Test
    @WithMockUser(roles = "ADMINISTRADOR")
    void unPostSinTokenCsrfEsRechazado() throws Exception {
        mvc.perform(post("/pagos/90/anular").param("idCita", "600").param("motivo", "Pago duplicado"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/pagos/90/anular").param("idCita", "600").param("motivo", "Pago duplicado").with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(roles = "ADMINISTRADOR")
    void unPostConTokenCsrfValidoSeProcesa() throws Exception {
        when(usuarioSesionService.requerir(any())).thenReturn(
                new UsuarioSesionDTO(1L, "Ana", "Ana Torres", "AT", "ADMINISTRADOR", "Administrador"));
        when(pagoService.anular(any(), eq(90L), anyString())).thenReturn(600L);

        mvc.perform(post("/pagos/90/anular").param("idCita", "600").param("motivo", "Pago duplicado").with(csrf()))
                .andExpect(redirectedUrl("/citas/600#pagos"));
    }

    @Test
    void elLoginTambienExigeCsrf() throws Exception {
        mvc.perform(post("/authenticate").param("correo", "admin@demo.pe").param("password", "Demo1234!"))
                .andExpect(status().isForbidden());
    }

    @Test
    void elMensajeDeErrorEsElMismoExistaONoElCorreo() throws Exception {
        when(userDetailsService.loadUserByUsername("noexiste@demo.pe"))
                .thenThrow(new UsernameNotFoundException("Usuario no encontrado"));
        when(userDetailsService.loadUserByUsername("admin@demo.pe")).thenReturn(usuario("admin@demo.pe",
                "ROLE_ADMINISTRADOR"));

        mvc.perform(formLogin("/authenticate").userParameter("correo").user("noexiste@demo.pe")
                        .password("Demo1234!"))
                .andExpect(redirectedUrl("/login?error=true"));
        mvc.perform(formLogin("/authenticate").userParameter("correo").user("admin@demo.pe")
                        .password("clave-equivocada"))
                .andExpect(redirectedUrl("/login?error=true"));
    }

    @Test
    void elLoginCorrectoLlevaACadaRolASuPantalla() throws Exception {
        when(userDetailsService.loadUserByUsername("psico@demo.pe")).thenReturn(usuario("psico@demo.pe",
                "ROLE_PSICOLOGO"));
        when(userDetailsService.loadUserByUsername("recep@demo.pe")).thenReturn(usuario("recep@demo.pe",
                "ROLE_RECEPCIONISTA"));

        mvc.perform(formLogin("/authenticate").userParameter("correo").user("psico@demo.pe").password("Demo1234!"))
                .andExpect(redirectedUrl("/agenda"));
        mvc.perform(formLogin("/authenticate").userParameter("correo").user("recep@demo.pe").password("Demo1234!"))
                .andExpect(redirectedUrl("/dashboard"));
    }

    @Test
    void lasContrasenasSeGuardanSoloComoHashBcryptConSal() {
        String hash1 = passwordEncoder.encode("Demo1234!");
        String hash2 = passwordEncoder.encode("Demo1234!");

        assertThat(passwordEncoder).isInstanceOf(BCryptPasswordEncoder.class);
        assertThat(hash1).startsWith("$2a$10$").hasSize(60).doesNotContain("Demo1234!");
        assertThat(hash1).isNotEqualTo(hash2);
        assertThat(passwordEncoder.matches("Demo1234!", hash1)).isTrue();
        assertThat(passwordEncoder.matches("demo1234!", hash1)).isFalse();
    }

    private User usuario(String correo, String rol) {
        return new User(correo, passwordEncoder.encode("Demo1234!"), List.of(new SimpleGrantedAuthority(rol)));
    }
}
