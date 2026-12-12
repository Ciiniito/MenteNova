package com.mentenova.controller;

import com.mentenova.util.JsonParaVistas;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pone {@link JsonParaVistas} en el modelo de las páginas con gráficos, para escribir sus datos en
 * {@code <script type="application/json" th:utext="${jsonVista.de(...)}">}. Thymeleaf 3.1 no
 * permite referencias a beans con {@code @} en esas expresiones.
 */
@ControllerAdvice(assignableTypes = {DashboardController.class, ReporteController.class})
public class GraficosModelAdvice {

    private final JsonParaVistas jsonVista;

    public GraficosModelAdvice(JsonMapper mapper) {
        this.jsonVista = new JsonParaVistas(mapper);
    }

    @ModelAttribute("jsonVista")
    public JsonParaVistas jsonVista() {
        return jsonVista;
    }
}
