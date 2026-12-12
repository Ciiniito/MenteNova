package com.mentenova.controller;

import com.mentenova.config.ZonaHorariaConfig;
import com.mentenova.entity.Rol;
import com.mentenova.entity.Usuario;
import com.mentenova.repository.RolRepository;
import com.mentenova.repository.UsuarioRepository;
import com.mentenova.security.MethodSecurityConfig;
import com.mentenova.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(RegistroController.class)
@Import({SecurityConfig.class, MethodSecurityConfig.class, ZonaHorariaConfig.class})
class RegistroControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UsuarioRepository usuarios;

    @MockitoBean
    private RolRepository roles;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @Test
    void unCorreoNuevoCreaLaCuentaComoPacienteConLaClaveCifrada() throws Exception {
        Rol paciente = new Rol();
        paciente.setNombre("PACIENTE");
        when(usuarios.existsByCorreoIgnoreCase("nuevo@demo.pe")).thenReturn(false);
        when(roles.findByNombre("PACIENTE")).thenReturn(Optional.of(paciente));

        mvc.perform(registro("Nuevo@Demo.pe", "Clave1234"))
                .andExpect(redirectedUrl("/login"))
                .andExpect(flash().attribute("exito", RegistroController.MENSAJE_REGISTRO));

        ArgumentCaptor<Usuario> guardado = ArgumentCaptor.forClass(Usuario.class);
        verify(usuarios).save(guardado.capture());
        assertThat(guardado.getValue().getCorreo()).isEqualTo("nuevo@demo.pe");
        assertThat(guardado.getValue().getRol().getNombre()).isEqualTo("PACIENTE");
        assertThat(guardado.getValue().getPasswordHash()).startsWith("$2a$10$").doesNotContain("Clave1234");
    }

    @Test
    void unCorreoYaRegistradoRecibeExactamenteLaMismaRespuestaYNoSeDuplica() throws Exception {
        when(usuarios.existsByCorreoIgnoreCase("existe@demo.pe")).thenReturn(true);

        mvc.perform(registro("existe@demo.pe", "Clave1234"))
                .andExpect(redirectedUrl("/login"))
                .andExpect(flash().attribute("exito", RegistroController.MENSAJE_REGISTRO));

        verify(usuarios, never()).save(any());
    }

    @Test
    void rechazaContrasenasDebiles() throws Exception {
        mvc.perform(registro("nuevo@demo.pe", "corta1"))
                .andExpect(status().isOk())
                .andExpect(view().name("registro"))
                .andExpect(model().attributeHasFieldErrors("registroDTO", "password"));
        mvc.perform(registro("nuevo@demo.pe", "sololetras"))
                .andExpect(model().attributeHasFieldErrors("registroDTO", "password"));

        verify(usuarios, never()).save(any());
    }

    private static MockHttpServletRequestBuilder registro(String correo, String password) {
        return post("/registro").with(csrf())
                .param("nombres", "Ana").param("apellidos", "Torres Vega")
                .param("correo", correo).param("password", password).param("telefono", "987654321");
    }
}
