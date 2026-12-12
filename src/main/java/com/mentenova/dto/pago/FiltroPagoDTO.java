package com.mentenova.dto.pago;

import java.time.LocalDate;

public record FiltroPagoDTO(LocalDate desde, LocalDate hasta, String estado, String medioPago, String paciente) {
}
