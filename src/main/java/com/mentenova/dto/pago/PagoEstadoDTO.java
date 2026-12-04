package com.mentenova.dto.pago;

import java.math.BigDecimal;

public record PagoEstadoDTO(Long id, Long idCita, BigDecimal monto, String medioPago, String estado) {
}
