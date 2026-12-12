package com.mentenova.dto.pago;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

public record PagoFilaDTO(
        Long id,
        Long idCita,
        LocalDate fechaCita,
        LocalTime horaCita,
        String paciente,
        String psicologo,
        BigDecimal monto,
        String medioPago,
        String estado,
        LocalDateTime fechaPago,
        String numeroOperacion,
        LocalDateTime fechaRegistro) {
}
