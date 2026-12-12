package com.mentenova.dto.pago;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record PagoDTO(
        Long id,
        BigDecimal monto,
        String medioPago,
        String estado,
        LocalDateTime fechaPago,
        String numeroOperacion,
        String registradoPor,
        LocalDateTime fechaRegistro) {

    public boolean activo() {
        return "PENDIENTE".equals(estado) || "PAGADO".equals(estado);
    }
}
