package com.mentenova.dto.pago;

import java.math.BigDecimal;

public record TotalesPagoDTO(BigDecimal cobrado, long pagados, BigDecimal pendiente, long pendientes, long anulados) {
}
