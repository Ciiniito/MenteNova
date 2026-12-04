package com.mentenova.dto.cita;

import java.time.LocalDateTime;

public record AtencionDTO(boolean atendido, String observacionAdministrativa, LocalDateTime fechaRegistro) {
}
