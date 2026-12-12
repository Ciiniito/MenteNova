package com.mentenova.service;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

public final class ValidadorDatosClinicos {

    public static final String MENSAJE =
            "Registra solo información administrativa: no incluyas diagnósticos, síntomas ni medicación (RN07).";

    private static final Pattern TERMINOS_CLINICOS = Pattern.compile(
            "\\b(diagnostic\\w*|cie ?-?1[01]|dsm\\w*|trastorn\\w*|medicacion\\w*|medicament\\w*|farmac\\w*"
                    + "|psicofarmac\\w*|dosis|sintoma\\w*|patologi\\w*|historia clinica)\\b");

    private static final Pattern MARCAS_DIACRITICAS = Pattern.compile("\\p{M}+");

    private ValidadorDatosClinicos() {
    }

    public static boolean contieneDatosClinicos(String texto) {
        if (texto == null || texto.isBlank()) {
            return false;
        }
        String normalizado = MARCAS_DIACRITICAS.matcher(Normalizer.normalize(texto, Normalizer.Form.NFD))
                .replaceAll("")
                .toLowerCase(Locale.ROOT);
        return TERMINOS_CLINICOS.matcher(normalizado).find();
    }
}
