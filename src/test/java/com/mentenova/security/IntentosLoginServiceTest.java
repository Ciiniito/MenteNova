package com.mentenova.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class IntentosLoginServiceTest {

    private static final String CORREO = "rosa@demo.pe";

    private static final class RelojManual extends Clock {
        private Instant ahora = Instant.parse("2026-11-15T15:00:00Z");

        void avanzar(Duration tiempo) {
            ahora = ahora.plus(tiempo);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("America/Lima");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return ahora;
        }
    }

    private final RelojManual reloj = new RelojManual();
    private final IntentosLoginService servicio = new IntentosLoginService(reloj, 5, 15);

    @Test
    void cuatroFallosNoBloqueanPeroElQuintoSi() {
        fallar(4);
        assertThat(servicio.estaBloqueado(CORREO)).isFalse();

        fallar(1);

        assertThat(servicio.estaBloqueado(CORREO)).isTrue();
    }

    @Test
    void elBloqueoTerminaSoloAlPasarElTiempo() {
        fallar(5);

        reloj.avanzar(Duration.ofMinutes(14));
        assertThat(servicio.estaBloqueado(CORREO)).isTrue();
        reloj.avanzar(Duration.ofMinutes(2));

        assertThat(servicio.estaBloqueado(CORREO)).isFalse();
    }

    @Test
    void losIntentosDuranteElBloqueoNoLoAlargan() {
        fallar(5);
        reloj.avanzar(Duration.ofMinutes(10));
        fallar(20);

        reloj.avanzar(Duration.ofMinutes(6));

        assertThat(servicio.estaBloqueado(CORREO)).isFalse();
    }

    @Test
    void unIngresoCorrectoReiniciaElContador() {
        fallar(4);
        servicio.reiniciar(CORREO);
        fallar(4);

        assertThat(servicio.estaBloqueado(CORREO)).isFalse();
    }

    @Test
    void losFallosAntiguosNoSeAcumulan() {
        fallar(4);
        reloj.avanzar(Duration.ofMinutes(16));
        fallar(4);

        assertThat(servicio.estaBloqueado(CORREO)).isFalse();
    }

    @Test
    void elCorreoSeComparaSinMayusculasNiEspaciosYCadaCuentaVaAparte() {
        for (int i = 0; i < 5; i++) {
            servicio.registrarFallo(i % 2 == 0 ? "  ROSA@Demo.pe " : CORREO);
        }

        assertThat(servicio.estaBloqueado(CORREO)).isTrue();
        assertThat(servicio.estaBloqueado("otra@demo.pe")).isFalse();
    }

    @Test
    void tambienCuentaCorreosQueNoExistenParaNoRevelarCualesEstanRegistrados() {
        for (int i = 0; i < 5; i++) {
            servicio.registrarFallo("noexiste@demo.pe");
        }

        assertThat(servicio.estaBloqueado("noexiste@demo.pe")).isTrue();
    }

    private void fallar(int veces) {
        for (int i = 0; i < veces; i++) {
            servicio.registrarFallo(CORREO);
        }
    }
}
