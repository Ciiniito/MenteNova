package com.mentenova.monitoreo;

import com.mentenova.dto.notificacion.NotificacionDTO;
import com.mentenova.repository.CitaConsultaRepository;
import com.mentenova.repository.NotificacionRepository;
import com.mentenova.tareas.EjecucionTarea;
import com.mentenova.tareas.RegistroEjecuciones;
import com.mentenova.tareas.TareasProgramadas;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.CountAtBucket;
import io.micrometer.core.instrument.distribution.HistogramSnapshot;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import io.micrometer.core.instrument.search.Search;
import org.springframework.boot.health.actuate.endpoint.CompositeHealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Service
public class PanelMonitoreoService {

    private static final long META_NANOS = MetricasNegocio.META_RNF05.toNanos();
    private static final List<String> URIS_EXCLUIDAS = List.of("/actuator", "/css", "/js", "/images", "/**", "/error");

    private final MeterRegistry registro;
    private final HealthEndpoint salud;
    private final RegistroEjecuciones ejecuciones;
    private final NotificacionRepository notificaciones;
    private final CitaConsultaRepository citas;
    private final Environment entorno;
    private final Clock reloj;

    public PanelMonitoreoService(MeterRegistry registro, HealthEndpoint salud, RegistroEjecuciones ejecuciones,
                                 NotificacionRepository notificaciones, CitaConsultaRepository citas,
                                 Environment entorno, Clock reloj) {
        this.registro = registro;
        this.salud = salud;
        this.ejecuciones = ejecuciones;
        this.notificaciones = notificaciones;
        this.citas = citas;
        this.entorno = entorno;
        this.reloj = reloj;
    }

    public record Salud(String estado, Map<String, String> componentes) {
        public boolean arriba() {
            return "UP".equals(estado);
        }
    }

    public record Jvm(double heapUsadoMb, double heapMaximoMb, double porcentajeHeap, long hilos, double cpuPorcentaje,
                      long minutosActivo, double conexionesActivas, double conexionesMaximas) {
    }

    public record Endpoint(String metodo, String uri, long peticiones, double promedioMs, double maximoMs, Double p95Ms) {
        public boolean superaMeta() {
            return (p95Ms != null ? p95Ms : promedioMs) > MetricasNegocio.META_RNF05.toMillis();
        }
    }

    public record Http(long peticiones, double promedioMs, double maximoMs, long errores4xx, long errores5xx,
                       long lentas, Double porcentajeDentroMeta, List<Endpoint> masLentos) {
        public double tasaError5xx() {
            return peticiones == 0 ? 0 : errores5xx * 100.0 / peticiones;
        }
    }

    public record Negocio(long agendamientos, double agendamientoPromedioMs, double agendamientoMaximoMs,
                          long citasRegistradas, long citasReprogramadas, long pagosRegistrados,
                          long recordatoriosEnviados, long recordatoriosConError, long loginsExitosos,
                          long loginsFallidos, long accesosDenegados) {
    }

    public record Tarea(String nombre, String descripcion, String cron, Optional<EjecucionTarea> ultima) {
    }

    public record Panel(LocalDateTime generadoEn, Salud salud, Jvm jvm, Http http, Negocio negocio, List<Tarea> tareas,
                        boolean planificadorActivo, Map<String, Long> notificacionesPorEstado,
                        List<NotificacionDTO> ultimasNotificaciones, long confirmadasSinAtencion) {
    }

    public Panel construir() {
        return new Panel(LocalDateTime.now(reloj), salud(), jvm(), http(), negocio(), tareas(),
                entorno.getProperty("app.tareas.habilitadas", Boolean.class, true),
                notificaciones.conteoPorEstado(), notificaciones.recientes(10),
                citas.contarConfirmadasVencidas(LocalDateTime.now(reloj)));
    }

    Salud salud() {
        HealthDescriptor general = salud.health();
        Map<String, String> componentes = new LinkedHashMap<>();
        if (general instanceof CompositeHealthDescriptor compuesta) {
            compuesta.getComponents().forEach((nombre, componente) ->
                    componentes.put(nombre, componente.getStatus().getCode()));
        }
        return new Salud(general.getStatus().getCode(), componentes);
    }

    Jvm jvm() {
        double usado = suma(registro.find("jvm.memory.used").tag("area", "heap"));
        double maximo = registro.find("jvm.memory.max").tag("area", "heap").gauges().stream()
                .mapToDouble(Gauge::value).filter(v -> v > 0).sum();
        TimeGauge uptime = registro.find("process.uptime").timeGauge();
        return new Jvm(
                usado / 1_048_576,
                maximo / 1_048_576,
                maximo > 0 ? usado * 100 / maximo : 0,
                (long) valor("jvm.threads.live"),
                valor("process.cpu.usage") * 100,
                uptime == null ? 0 : (long) uptime.value(TimeUnit.MINUTES),
                valor("hikaricp.connections.active"),
                valor("hikaricp.connections.max"));
    }

    Http http() {
        long peticiones = 0;
        double tiempoTotal = 0;
        double maximo = 0;
        long e4 = 0;
        long e5 = 0;
        long dentroMeta = 0;
        boolean conHistograma = false;
        Map<String, List<Timer>> porEndpoint = new LinkedHashMap<>();
        for (Timer timer : registro.find("http.server.requests").timers()) {
            String uri = String.valueOf(timer.getId().getTag("uri"));
            if (URIS_EXCLUIDAS.stream().anyMatch(uri::startsWith)) {
                continue;
            }
            String status = String.valueOf(timer.getId().getTag("status"));
            peticiones += timer.count();
            tiempoTotal += timer.totalTime(TimeUnit.MILLISECONDS);
            maximo = Math.max(maximo, timer.max(TimeUnit.MILLISECONDS));
            if (status.startsWith("4")) {
                e4 += timer.count();
            } else if (status.startsWith("5")) {
                e5 += timer.count();
            }
            Long dentro = contarHastaMeta(timer.takeSnapshot());
            if (dentro != null) {
                conHistograma = true;
                dentroMeta += dentro;
            } else {
                dentroMeta += timer.count();
            }
            porEndpoint.computeIfAbsent(timer.getId().getTag("method") + " " + uri, k -> new ArrayList<>()).add(timer);
        }
        List<Endpoint> endpoints = new ArrayList<>();
        porEndpoint.forEach((clave, timers) -> {
            long n = timers.stream().mapToLong(Timer::count).sum();
            if (n == 0) {
                return;
            }
            double total = timers.stream().mapToDouble(t -> t.totalTime(TimeUnit.MILLISECONDS)).sum();
            double max = timers.stream().mapToDouble(t -> t.max(TimeUnit.MILLISECONDS)).max().orElse(0);
            Double p95 = timers.stream().map(t -> percentil95(t.takeSnapshot())).filter(v -> v != null)
                    .max(Double::compare).orElse(null);
            String[] partes = clave.split(" ", 2);
            endpoints.add(new Endpoint(partes[0], partes[1], n, total / n, max, p95));
        });
        endpoints.sort(Comparator.comparingDouble(Endpoint::promedioMs).reversed());
        return new Http(peticiones, peticiones == 0 ? 0 : tiempoTotal / peticiones, maximo, e4, e5,
                peticiones - dentroMeta,
                peticiones == 0 || !conHistograma ? null : dentroMeta * 100.0 / peticiones,
                endpoints.stream().limit(8).toList());
    }

    Negocio negocio() {
        List<Timer> agenda = new ArrayList<>(registro.find(MetricasNegocio.AGENDAMIENTO).timers());
        long n = agenda.stream().mapToLong(Timer::count).sum();
        double total = agenda.stream().mapToDouble(t -> t.totalTime(TimeUnit.MILLISECONDS)).sum();
        double max = agenda.stream().mapToDouble(t -> t.max(TimeUnit.MILLISECONDS)).max().orElse(0);
        return new Negocio(
                n,
                n == 0 ? 0 : total / n,
                max,
                contar(registro.find(MetricasNegocio.OPERACIONES_CITA).tag("operacion", "registrar").tag("resultado", "exito")),
                contar(registro.find(MetricasNegocio.OPERACIONES_CITA).tag("operacion", "reprogramar").tag("resultado", "exito")),
                contar(registro.find(MetricasNegocio.PAGOS)),
                contar(registro.find(MetricasNegocio.RECORDATORIOS).tag("resultado", "enviado")),
                contar(registro.find(MetricasNegocio.RECORDATORIOS).tag("resultado", "error")),
                contar(registro.find(MetricasNegocio.LOGIN).tag("resultado", "exito")),
                contar(registro.find(MetricasNegocio.LOGIN).tag("resultado", "fallido")),
                contar(registro.find(MetricasNegocio.ACCESO_DENEGADO)));
    }

    List<Tarea> tareas() {
        return List.of(
                new Tarea(TareasProgramadas.RECORDATORIOS,
                        "Genera y envía recordatorios de citas confirmadas que empiezan en las próximas "
                                + entorno.getProperty("app.tareas.recordatorios.horas-anticipacion", "24") + " horas.",
                        entorno.getProperty("app.tareas.recordatorios.cron", "0 */15 * * * *"),
                        ejecuciones.ultima(TareasProgramadas.RECORDATORIOS)),
                new Tarea(TareasProgramadas.CITAS_VENCIDAS,
                        "Cancela citas pendientes cuyo horario ya pasó y avisa de confirmadas sin atención registrada.",
                        entorno.getProperty("app.tareas.citas-vencidas.cron", "0 30 0 * * *"),
                        ejecuciones.ultima(TareasProgramadas.CITAS_VENCIDAS)));
    }

    private static Long contarHastaMeta(HistogramSnapshot snapshot) {
        for (CountAtBucket bucket : snapshot.histogramCounts()) {
            if ((long) bucket.bucket(TimeUnit.NANOSECONDS) == META_NANOS) {
                return (long) bucket.count();
            }
        }
        return null;
    }

    private static Double percentil95(HistogramSnapshot snapshot) {
        for (ValueAtPercentile p : snapshot.percentileValues()) {
            if (Math.abs(p.percentile() - 0.95) < 0.001) {
                return p.value(TimeUnit.MILLISECONDS);
            }
        }
        return null;
    }

    private double valor(String nombre) {
        Gauge gauge = registro.find(nombre).gauge();
        return gauge == null || Double.isNaN(gauge.value()) ? 0 : gauge.value();
    }

    private static double suma(Search busqueda) {
        return busqueda.gauges().stream().mapToDouble(Gauge::value).sum();
    }

    private static long contar(Search busqueda) {
        return (long) busqueda.counters().stream().mapToDouble(Counter::count).sum();
    }
}
