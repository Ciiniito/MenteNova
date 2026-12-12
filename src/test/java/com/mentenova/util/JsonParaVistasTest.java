package com.mentenova.util;

import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JsonParaVistasTest {

    record Fila(String nombre, BigDecimal monto) {
    }

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final JsonParaVistas json = new JsonParaVistas(mapper);

    @Test
    void escapaLosCaracteresQuePodrianCerrarLaEtiquetaScriptOInyectarHtml() {
        String salida = json.de(List.of(new Fila("</script><script>alert('x')</script> & O'Brien", BigDecimal.ONE)));

        assertThat(salida).doesNotContain("<", ">", "&", "'");
    }

    @Test
    void produceJsonValidoQueConservaLosDatosOriginales() {
        Fila original = new Fila("Ñúñez O'Brien <b> & cía", new BigDecimal("150.00"));

        String salida = json.de(List.of(original));

        List<Fila> leido = mapper.readValue(salida, new TypeReference<List<Fila>>() {
        });
        assertThat(leido).containsExactly(original);
    }

    @Test
    void unValorNuloSeConvierteEnNullDeJson() {
        assertThat(json.de(null)).isEqualTo("null");
    }
}
