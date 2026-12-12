package com.mentenova.dto.usuario;

import java.time.LocalDateTime;

public record UsuarioFilaDTO(Long id, String nombreCompleto, String correo, String telefono, String rol,
                             boolean activo, LocalDateTime fechaCreacion, boolean rolEditable, boolean propio,
                             boolean bloqueado) {

    public String etiquetaRol() {
        return com.mentenova.service.UsuarioAdminService.etiquetaRol(rol);
    }
}
