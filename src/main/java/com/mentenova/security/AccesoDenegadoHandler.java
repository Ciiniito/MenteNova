package com.mentenova.security;

import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.util.Enmascarar;
import io.micrometer.core.instrument.Metrics;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.csrf.CsrfException;

import java.io.IOException;

public class AccesoDenegadoHandler implements AccessDeniedHandler {

    private static final Logger log = LoggerFactory.getLogger("mentenova.seguridad");

    private final AccessDeniedHandler delegado = new AccessDeniedHandlerImpl();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
            throws IOException, ServletException {
        String motivo = ex instanceof CsrfException ? "csrf" : "rol";
        Authentication autenticacion = SecurityContextHolder.getContext().getAuthentication();
        String usuario = autenticacion == null || autenticacion instanceof AnonymousAuthenticationToken
                ? null : autenticacion.getName();
        log.warn("Acceso denegado motivo={} metodo={} ruta={} usuario={} ip={}", motivo, request.getMethod(),
                request.getRequestURI(), Enmascarar.correo(usuario), request.getRemoteAddr());
        Metrics.counter(MetricasNegocio.ACCESO_DENEGADO, "motivo", motivo).increment();
        delegado.handle(request, response, ex);
    }
}
