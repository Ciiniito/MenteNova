package com.mentenova.service;

import com.mentenova.dto.reporte.CitaReporteDTO;
import com.mentenova.dto.reporte.ConteoEstadoDTO;
import com.mentenova.dto.reporte.FiltroReporte;
import com.mentenova.dto.reporte.ReporteCitasDTO;
import com.mentenova.dto.reporte.ReporteInasistenciasDTO;
import com.mentenova.dto.reporte.ResumenEstadosDTO;
import com.mentenova.dto.reporte.TasasDTO;
import com.mentenova.repository.ReporteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReporteServiceTest {

    @Mock
    private ReporteRepository repositorio;

    private ReporteService servicio;

    @BeforeEach
    void crearServicio() {
        Clock reloj = Clock.fixed(Instant.parse("2026-11-15T15:00:00Z"), ZoneId.of("America/Lima"));
        servicio = new ReporteService(repositorio, reloj);
    }

    @Test
    void laTasaDeInasistenciaSeCalculaSobreLasCitasQueDebianAtenderse() {
        TasasDTO tasas = TasasDTO.de("Total", 20, 8, 2, 5);

        assertThat(tasas.tasaInasistencia()).isEqualTo(20.0);
        assertThat(tasas.tasaCancelacion()).isEqualTo(25.0);
    }

    @Test
    void lasTasasSeRedondeanAUnDecimal() {
        TasasDTO tasas = TasasDTO.de("Total", 3, 2, 1, 1);

        assertThat(tasas.tasaInasistencia()).isEqualTo(33.3);
        assertThat(tasas.tasaCancelacion()).isEqualTo(33.3);
    }

    @Test
    void sinCitasLaTasaQuedaVaciaEnLugarDeDividirEntreCero() {
        TasasDTO tasas = TasasDTO.de("Total", 0, 0, 0, 0);

        assertThat(tasas.tasaInasistencia()).isNull();
        assertThat(tasas.tasaCancelacion()).isNull();
    }

    @Test
    void elResumenSumaTodosLosEstadosYDevuelveCeroParaLosAusentes() {
        ResumenEstadosDTO resumen = ResumenEstadosDTO.de(List.of(
                new ConteoEstadoDTO("ATENDIDA", "Atendida", 7, 70.0), new ConteoEstadoDTO("CANCELADA", "Cancelada", 3, 30.0)));

        assertThat(resumen.total()).isEqualTo(10);
        assertThat(resumen.cantidad("ATENDIDA")).isEqualTo(7);
        assertThat(resumen.cantidad("NO_ASISTIO")).isZero();
    }

    @Test
    void elReporteDeCitasUsaElMesActualYDescartaFiltrosNoPermitidos() {
        when(repositorio.listarCitas(any(), anyInt())).thenReturn(List.of());
        when(repositorio.resumirPorEstado(any())).thenReturn(ResumenEstadosDTO.de(List.of()));
        when(repositorio.distribucionPorPsicologo(any())).thenReturn(List.of());
        FiltroReporte filtro = new FiltroReporte();
        filtro.setModalidad(" virtual ");
        filtro.setEstado("'; DROP TABLE cita; --");

        servicio.reporteCitas(filtro);

        assertThat(filtro.getDesde()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(filtro.getHasta()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(filtro.getModalidad()).isEqualTo("VIRTUAL");
        assertThat(filtro.getEstado()).isNull();
    }

    @Test
    void elDetalleDeCitasSeLimitaAQuinientasFilas() {
        when(repositorio.listarCitas(any(), anyInt()))
                .thenReturn(Collections.nCopies(ReporteService.LIMITE_DETALLE + 1, (CitaReporteDTO) null));
        when(repositorio.resumirPorEstado(any())).thenReturn(ResumenEstadosDTO.de(List.of()));
        when(repositorio.distribucionPorPsicologo(any())).thenReturn(List.of());

        ReporteCitasDTO reporte = servicio.reporteCitas(new FiltroReporte());

        assertThat(reporte.detalle()).hasSize(ReporteService.LIMITE_DETALLE);
        assertThat(reporte.detalleTruncado()).isTrue();
    }

    @Test
    void laTendenciaCompletaConCeroLasSemanasSinCitas() {
        FiltroReporte filtro = new FiltroReporte(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 22), null);
        when(repositorio.tasasPorPeriodo(any(), anyBoolean())).thenReturn(Map.of(
                LocalDate.of(2026, 11, 9), TasasDTO.de("", 10, 6, 2, 2)));
        when(repositorio.calcularTasas(any(), anyString())).thenReturn(TasasDTO.de("Total del periodo", 10, 6, 2, 2));

        ReporteInasistenciasDTO reporte = servicio.reporteInasistencias(filtro, false);

        assertThat(reporte.agrupacion()).isEqualTo(ReporteService.AGRUPACION_SEMANA);
        assertThat(reporte.tendencia()).extracting(TasasDTO::etiqueta)
                .containsExactly("Sem. 02/11", "Sem. 09/11", "Sem. 16/11");
        assertThat(reporte.tendencia()).extracting(TasasDTO::registradas).containsExactly(0L, 10L, 0L);
        assertThat(reporte.tendencia().get(1).tasaInasistencia()).isEqualTo(25.0);
        assertThat(reporte.porPsicologo()).isEmpty();
    }

    @Test
    void periodosLargosSeAgrupanPorMes() {
        FiltroReporte filtro = new FiltroReporte(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 11, 15), null);
        when(repositorio.tasasPorPeriodo(any(), anyBoolean())).thenReturn(Map.of());
        when(repositorio.calcularTasas(any(), anyString())).thenReturn(TasasDTO.de("Total del periodo", 0, 0, 0, 0));

        ReporteInasistenciasDTO reporte = servicio.reporteInasistencias(filtro, false);

        assertThat(reporte.agrupacion()).isEqualTo(ReporteService.AGRUPACION_MES);
        assertThat(reporte.tendencia()).hasSize(11);
        assertThat(reporte.tendencia().get(0).etiqueta()).isEqualTo("Enero 2026");
    }
}
