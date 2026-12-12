package com.mentenova.dto.usuario;

public record RolResumenDTO(String nombre, String descripcion, boolean activo, long usuarios, long usuariosActivos,
                            boolean asignable) {

    public String etiqueta() {
        return com.mentenova.service.UsuarioAdminService.etiquetaRol(nombre);
    }
}
