package com.mentenova.monitoreo;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;

@Component
public class MetricasNegocio {

    public static final String AGENDAMIENTO = "mentenova.citas.agendamiento";
    public static final String OPERACIONES_CITA = "mentenova.citas.operaciones";
    public static final String PAGOS = "mentenova.pagos.registrados";
    public static final String MONTO_PAGOS = "mentenova.pagos.monto";
    public static final String RECORDATORIOS = "mentenova.recordatorios";
    public static final String TAREAS = "mentenova.tareas.duracion";
    public static final String LOGIN = "mentenova.seguridad.login";
    public static final String ACCESO_DENEGADO = "mentenova.seguridad.acceso.denegado";

    public static final Duration META_RNF05 = Duration.ofSeconds(2);

    private final MeterRegistry registro;

    public MetricasNegocio(MeterRegistry registro) {
        this.registro = registro;
    }

    public Timer.Sample iniciar() {
        return Timer.start(registro);
    }

    public void agendamiento(Timer.Sample muestra, String operacion, boolean exito) {
        String resultado = exito ? "exito" : "rechazo";
        muestra.stop(Timer.builder(AGENDAMIENTO)
                .description("Duración de registrar o reprogramar una cita")
                .tag("operacion", operacion)
                .tag("resultado", resultado)
                .publishPercentiles(0.5, 0.95)
                .serviceLevelObjectives(Duration.ofMillis(500), META_RNF05)
                .register(registro));
        operacionCita(operacion, resultado);
    }

    public void operacionCita(String operacion, String resultado) {
        registro.counter(OPERACIONES_CITA, "operacion", operacion, "resultado", resultado).increment();
    }

    public void pagoRegistrado(String estado, BigDecimal monto) {
        registro.counter(PAGOS, "estado", estado).increment();
        DistributionSummary.builder(MONTO_PAGOS)
                .description("Monto de los pagos registrados (soles)")
                .baseUnit("soles")
                .register(registro)
                .record(monto.doubleValue());
    }

    public void recordatorios(String resultado, int cantidad) {
        if (cantidad > 0) {
            registro.counter(RECORDATORIOS, "resultado", resultado).increment(cantidad);
        }
    }

    public void tarea(String tarea, String resultado, Duration duracion) {
        Timer.builder(TAREAS)
                .description("Duración de las tareas programadas")
                .tag("tarea", tarea)
                .tag("resultado", resultado)
                .register(registro)
                .record(duracion);
    }

    public void login(String resultado) {
        registro.counter(LOGIN, "resultado", resultado).increment();
    }
}
