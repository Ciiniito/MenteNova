package com.mentenova.service;

import com.mentenova.dto.TramoHorario;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CalculadorDisponibilidadTest {

    private static TramoHorario tramo(String inicio, String fin) {
        return new TramoHorario(LocalTime.parse(inicio), LocalTime.parse(fin));
    }

    @Test
    void uneFranjasQueSeSolapanOSeTocan() {
        List<TramoHorario> unidas = CalculadorDisponibilidad.unir(List.of(
                tramo("11:00", "12:00"), tramo("09:00", "10:00"), tramo("10:00", "10:30"), tramo("11:30", "13:00")));

        assertThat(unidas).containsExactly(tramo("09:00", "10:30"), tramo("11:00", "13:00"));
    }

    @Test
    void unaCitaPartiendoLaFranjaDejaDosHuecos() {
        List<TramoHorario> libres = CalculadorDisponibilidad.restar(
                List.of(tramo("09:00", "14:00")), List.of(tramo("10:00", "11:00")));

        assertThat(libres).containsExactly(tramo("09:00", "10:00"), tramo("11:00", "14:00"));
    }

    @Test
    void ocupacionesQueSoloTocanElBordeNoQuitanTiempo() {
        List<TramoHorario> libres = CalculadorDisponibilidad.restar(
                List.of(tramo("09:00", "14:00")), List.of(tramo("08:00", "09:00"), tramo("14:00", "15:00")));

        assertThat(libres).containsExactly(tramo("09:00", "14:00"));
    }

    @Test
    void unBloqueoQueCubreTodaLaFranjaLaEliminaPorCompleto() {
        List<TramoHorario> libres = CalculadorDisponibilidad.restar(
                List.of(tramo("09:00", "14:00")), List.of(tramo("08:00", "15:00")));

        assertThat(libres).isEmpty();
    }

    @Test
    void variasOcupacionesSeRestanEnOrden() {
        List<TramoHorario> libres = CalculadorDisponibilidad.restar(
                List.of(tramo("09:00", "14:00"), tramo("15:00", "20:00")),
                List.of(tramo("13:00", "16:00"), tramo("09:00", "09:30")));

        assertThat(libres).containsExactly(tramo("09:30", "13:00"), tramo("16:00", "20:00"));
    }

    @Test
    void unTramoConFinAnteriorAlInicioEsInvalido() {
        assertThatThrownBy(() -> tramo("10:00", "09:00"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tramo("10:00", "10:00"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
