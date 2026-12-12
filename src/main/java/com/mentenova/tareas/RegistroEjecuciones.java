package com.mentenova.tareas;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class RegistroEjecuciones {

    private final Map<String, EjecucionTarea> ultimas = new ConcurrentHashMap<>();

    public void registrar(EjecucionTarea ejecucion) {
        ultimas.put(ejecucion.tarea(), ejecucion);
    }

    public Optional<EjecucionTarea> ultima(String tarea) {
        return Optional.ofNullable(ultimas.get(tarea));
    }

    public Map<String, Optional<EjecucionTarea>> resumen() {
        Map<String, Optional<EjecucionTarea>> resumen = new LinkedHashMap<>();
        for (String tarea : TareasProgramadas.TAREAS) {
            resumen.put(tarea, ultima(tarea));
        }
        return resumen;
    }
}
