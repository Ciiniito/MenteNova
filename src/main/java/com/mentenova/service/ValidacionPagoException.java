package com.mentenova.service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public class ValidacionPagoException extends RuntimeException {

    public static final String GENERAL = "general";

    private final Map<String, String> errores;

    public ValidacionPagoException(Map<String, String> errores) {
        super("Datos del pago no válidos: " + errores);
        this.errores = Collections.unmodifiableMap(new LinkedHashMap<>(errores));
    }

    public Map<String, String> getErrores() {
        return errores;
    }

    public String mensaje() {
        return errores.values().stream().findFirst().orElse("Revisa los datos del pago.");
    }
}
