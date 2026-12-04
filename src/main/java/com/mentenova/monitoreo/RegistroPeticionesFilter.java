package com.mentenova.monitoreo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RegistroPeticionesFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger("mentenova.peticiones");

    private final long umbralLentoMs;

    public RegistroPeticionesFilter(@Value("${app.monitoreo.umbral-lento-ms:2000}") long umbralLentoMs) {
        this.umbralLentoMs = umbralLentoMs;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String ruta = request.getRequestURI().substring(request.getContextPath().length());
        return ruta.startsWith("/css/") || ruta.startsWith("/js/") || ruta.startsWith("/images/")
                || ruta.equals("/favicon.ico");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = UUID.randomUUID().toString().substring(0, 8);
        long inicio = System.nanoTime();
        MDC.put("requestId", id);
        MDC.put("ip", request.getRemoteAddr());
        response.setHeader("X-Request-Id", id);
        boolean fallo = false;
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException e) {
            fallo = true;
            log.error("Excepcion no controlada metodo={} ruta={} tipo={}", request.getMethod(), request.getRequestURI(),
                    e.getClass().getSimpleName());
            throw e;
        } finally {
            long ms = (System.nanoTime() - inicio) / 1_000_000;
            int estado = fallo ? HttpServletResponse.SC_INTERNAL_SERVER_ERROR : response.getStatus();
            if (ms > umbralLentoMs) {
                log.warn("Peticion lenta metodo={} ruta={} estado={} duracionMs={} umbralMs={}", request.getMethod(),
                        request.getRequestURI(), estado, ms, umbralLentoMs);
            } else if (estado >= 500) {
                log.warn("Peticion con error metodo={} ruta={} estado={} duracionMs={}", request.getMethod(),
                        request.getRequestURI(), estado, ms);
            } else {
                log.debug("Peticion metodo={} ruta={} estado={} duracionMs={}", request.getMethod(),
                        request.getRequestURI(), estado, ms);
            }
            MDC.remove("requestId");
            MDC.remove("ip");
            MDC.remove("usuario");
        }
    }
}
