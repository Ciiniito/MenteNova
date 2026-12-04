package com.mentenova.dto.cita;

public record AccionesCitaDTO(
        boolean confirmar,
        boolean reprogramar,
        boolean cancelar,
        boolean registrarAtencion,
        boolean corregirAtencion,
        boolean registrarPago,
        boolean anularPagos) {
}
