package com.mentenova.dto.cita;

import com.mentenova.dto.pago.PagoDTO;

import java.util.List;

public record CitaVistaDTO(
        CitaDetalleDTO cita,
        List<HistorialCitaDTO> historial,
        AtencionDTO atencion,
        List<PagoDTO> pagos,
        AccionesCitaDTO acciones) {
}
