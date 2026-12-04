package com.mentenova.service;

import com.mentenova.dto.cita.CitaEstadoDTO;
import com.mentenova.dto.cita.EventoHistorialDTO;
import com.mentenova.monitoreo.MetricasNegocio;
import com.mentenova.repository.CitaConsultaRepository;
import com.mentenova.repository.PagoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

@Service
public class MantenimientoCitasService {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoCitasService.class);
    static final String MOTIVO = "Cancelada automáticamente: la cita venció sin ser confirmada.";
    static final int LIMITE_POR_EJECUCION = 500;

    private final CitaConsultaRepository citas;
    private final PagoRepository pagos;
    private final MetricasNegocio metricas;
    private final Clock reloj;
    private final int minutosGracia;

    public MantenimientoCitasService(CitaConsultaRepository citas, PagoRepository pagos, MetricasNegocio metricas,
                                     Clock reloj,
                                     @Value("${app.tareas.citas-vencidas.minutos-gracia:60}") int minutosGracia) {
        this.citas = citas;
        this.pagos = pagos;
        this.metricas = metricas;
        this.reloj = reloj;
        this.minutosGracia = minutosGracia;
    }

    public record Resultado(int canceladas, long confirmadasSinCierre) {
        @Override
        public String toString() {
            return "pendientesCanceladas=" + canceladas + " confirmadasSinAtencion=" + confirmadasSinCierre;
        }
    }

    @Transactional
    public Resultado cerrarCitasVencidas() {
        Long sistema = citas.idUsuarioSistema().orElseThrow(() -> new IllegalStateException(
                "Falta la cuenta técnica sistema@mentenova.local: aplica database/cambios/002_flujo_citas_pagos_y_tareas.sql"));
        LocalDateTime limite = LocalDateTime.now(reloj).minusMinutes(minutosGracia);
        Short idCancelada = citas.idEstado(CitaService.CANCELADA)
                .orElseThrow(() -> new IllegalStateException("Falta el estado CANCELADA en estado_cita."));

        citas.registrarUsuarioAuditoria(sistema);
        int canceladas = 0;
        for (CitaEstadoDTO cita : citas.bloquearPendientesVencidas(limite, LIMITE_POR_EJECUCION)) {
            citas.actualizarEstado(cita.id(), idCancelada);
            citas.registrarHistorial(EventoHistorialDTO.cambioEstado(cita.id(), sistema, "CANCELADA",
                    cita.idEstado(), idCancelada, MOTIVO));
            pagos.anularPendientes(cita.id());
            metricas.operacionCita("cancelar_vencida", "exito");
            canceladas++;
        }
        long confirmadas = citas.contarConfirmadasVencidas(limite);
        if (canceladas > 0) {
            log.info("Se cancelaron {} citas pendientes vencidas", canceladas);
        }
        if (confirmadas > 0) {
            log.warn("Hay {} citas confirmadas vencidas sin registro de atencion; recepcion debe regularizarlas", confirmadas);
        }
        return new Resultado(canceladas, confirmadas);
    }
}
