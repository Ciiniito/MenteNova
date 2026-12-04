package com.mentenova.service;

import java.util.Map;

public class ValidacionUsuarioException extends RuntimeException {

    public static final String GENERAL = "general";

    private final transient Map<String, String> errores;

    public ValidacionUsuarioException(Map<String, String> errores) {
        super(String.join(" ", errores.values()));
        this.errores = Map.copyOf(errores);
    }

    public Map<String, String> getErrores() {
        return errores;
    }

    public String mensaje() {
        return errores.values().iterator().next();
    }
}
