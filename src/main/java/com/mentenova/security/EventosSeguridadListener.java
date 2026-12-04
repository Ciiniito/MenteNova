package com.mentenova.security;

import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.repository.UsuarioRepository;
import com.mentenova.util.Enmascarar;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.authentication.event.LogoutSuccessEvent;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Component
public class EventosSeguridadListener {

    private static final Logger log = LoggerFactory.getLogger("mentenova.seguridad");

    private final UsuarioRepository usuarios;
    private final NamedParameterJdbcTemplate jdbc;
    private final MetricasNegocio metricas;
    private final IntentosLoginService intentos;

    public EventosSeguridadListener(UsuarioRepository usuarios, NamedParameterJdbcTemplate jdbc,
                                    MetricasNegocio metricas, IntentosLoginService intentos) {
        this.intentos = intentos;
        this.usuarios = usuarios;
        this.jdbc = jdbc;
        this.metricas = metricas;
    }

    @EventListener
    public void loginExitoso(AuthenticationSuccessEvent evento) {
        Authentication autenticacion = evento.getAuthentication();
        String ip = ip(autenticacion);
        intentos.reiniciar(autenticacion.getName());
        if (esMonitoreo()) {
            log.debug("Autenticacion de monitoreo usuario={} ip={}", Enmascarar.correo(autenticacion.getName()), ip);
            return;
        }
        log.info("Inicio de sesion exitoso usuario={} rol={} ip={}", Enmascarar.correo(autenticacion.getName()),
                autenticacion.getAuthorities().stream().findFirst().map(Object::toString).orElse("-"), ip);
        metricas.login("exito");
        try {
            usuarios.findByCorreo(autenticacion.getName()).ifPresent(usuario -> jdbc.update("""
                    INSERT INTO auditoria (id_usuario, entidad, id_entidad, accion, valor_nuevo)
                    VALUES (:usuario, 'usuario', :usuario, 'LOGIN', jsonb_build_object('ip', :ip))
                    """, new MapSqlParameterSource("usuario", usuario.getId()).addValue("ip", ip)));
        } catch (RuntimeException e) {
            log.error("No se pudo auditar el inicio de sesion de {}", Enmascarar.correo(autenticacion.getName()), e);
        }
    }

    @EventListener
    public void loginFallido(AbstractAuthenticationFailureEvent evento) {
        Authentication autenticacion = evento.getAuthentication();
        log.warn("Inicio de sesion fallido usuario={} motivo={} ip={}", Enmascarar.correo(autenticacion.getName()),
                evento.getException().getClass().getSimpleName(), ip(autenticacion));
metricas.login("fallido");
        if (!(evento.getException() instanceof LockedException)) {
            intentos.registrarFallo(autenticacion.getName());
        }
    }

    @EventListener
    public void logout(LogoutSuccessEvent evento) {
        log.info("Cierre de sesion usuario={}", Enmascarar.correo(evento.getAuthentication().getName()));
    }

    private static boolean esMonitoreo() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes atributos) {
            HttpServletRequest request = atributos.getRequest();
            return request.getRequestURI().startsWith(request.getContextPath() + "/actuator");
        }
        return false;
    }

    private static String ip(Authentication autenticacion) {
        return autenticacion.getDetails() instanceof WebAuthenticationDetails detalles
                ? detalles.getRemoteAddress() : "-";
    }
}
