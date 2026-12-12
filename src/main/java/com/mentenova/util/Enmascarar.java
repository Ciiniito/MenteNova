package com.mentenova.util;

public final class Enmascarar {

    private static final String SIN_DATO = "-";

    private Enmascarar() {
    }

    public static String correo(String correo) {
        if (correo == null || correo.isBlank()) {
            return SIN_DATO;
        }
        String valor = correo.strip();
        int arroba = valor.indexOf('@');
        if (arroba <= 0) {
            return valor.length() <= 2 ? "***" : valor.substring(0, 2) + "***";
        }
        String usuario = valor.substring(0, arroba);
        String visible = usuario.length() <= 2 ? usuario.substring(0, 1) : usuario.substring(0, 2);
        return visible + "***" + valor.substring(arroba);
    }
}
