package com.mentenova.util;

import tools.jackson.core.SerializableString;
import tools.jackson.core.io.CharacterEscapes;
import tools.jackson.core.io.SerializedString;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Convierte datos a JSON para incrustarlos en las plantillas dentro de
 * {@code <script type="application/json">}. Escapa {@code < > & '} como escapes Unicode de JSON: el resultado
 * sigue siendo JSON válido, no puede cerrar la etiqueta script ni inyectar HTML, y la página no
 * necesita JavaScript en línea (la CSP prohíbe 'unsafe-inline').
 * Uso en Thymeleaf (ver GraficosModelAdvice): {@code th:utext="${jsonVista.de(valor)}"}.
 */
public class JsonParaVistas {

    private final ObjectWriter escritor;

    public JsonParaVistas(JsonMapper mapper) {
        this.escritor = mapper.writer().with(new EscapesHtml());
    }

    public String de(Object valor) {
        return escritor.writeValueAsString(valor);
    }

    private static final class EscapesHtml extends CharacterEscapes {

        private static final char[] CARACTERES = {'<', '>', '&', '\''};
        private final int[] codigos;

        EscapesHtml() {
            codigos = standardAsciiEscapesForJSON();
            for (char c : CARACTERES) {
                codigos[c] = ESCAPE_STANDARD;
            }
        }

        @Override
        public int[] getEscapeCodesForAscii() {
            return codigos;
        }

        @Override
        public SerializableString getEscapeSequence(int caracter) {
            return new SerializedString(String.format("\\u%04x", caracter));
        }
    }
}
