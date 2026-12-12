package com.mentenova.service;

import com.mentenova.util.Enmascarar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ValidadorDatosClinicosTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Diagnóstico de ansiedad generalizada",
            "Paciente con TRASTORNO de sueño",
            "Cambio de medicación",
            "Toma psicofármacos",
            "Ajuste de dosis",
            "Síntomas persistentes",
            "Revisar historia clínica",
            "Codificado CIE-10 F41",
            "Criterios DSM-5"})
    void detectaTerminosClinicosSinImportarTildesNiMayusculas(String texto) {
        assertThat(ValidadorDatosClinicos.contieneDatosClinicos(texto)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Paciente viaja fuera de Lima",
            "Reprogramado por cruce con el trabajo",
            "Primera consulta",
            "Llegó 10 minutos tarde",
            "Pago con Yape"})
    void permiteMotivosAdministrativos(String texto) {
        assertThat(ValidadorDatosClinicos.contieneDatosClinicos(texto)).isFalse();
    }

    @Test
    void textoVacioNoEsClinico() {
        assertThat(ValidadorDatosClinicos.contieneDatosClinicos(null)).isFalse();
        assertThat(ValidadorDatosClinicos.contieneDatosClinicos("   ")).isFalse();
    }

    @Test
    void enmascaraElCorreoAntesDeEscribirloEnLosLogs() {
        assertThat(Enmascarar.correo("rosa.huaman@demo.pe")).isEqualTo("ro***@demo.pe");
        assertThat(Enmascarar.correo("a@x.pe")).doesNotContain("a@").endsWith("@x.pe");
        assertThat(Enmascarar.correo(null)).isEqualTo("-");
        assertThat(Enmascarar.correo(" ")).isEqualTo("-");
    }
}
