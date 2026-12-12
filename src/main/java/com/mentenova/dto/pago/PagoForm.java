package com.mentenova.dto.pago;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public class PagoForm {

    @NotNull(message = "Indica el monto")
    @DecimalMin(value = "0.00", message = "El monto no puede ser negativo")
    @Digits(integer = 8, fraction = 2, message = "Usa un monto de hasta 8 enteros y 2 decimales")
    private BigDecimal monto;

    @NotBlank(message = "Selecciona el medio de pago")
    private String medioPago;

    @NotBlank(message = "Selecciona el estado del pago")
    private String estado = "PAGADO";

    @Size(max = 50, message = "El número de operación no puede exceder 50 caracteres")
    private String numeroOperacion;

    public BigDecimal getMonto() {
        return monto;
    }

    public void setMonto(BigDecimal monto) {
        this.monto = monto;
    }

    public String getMedioPago() {
        return medioPago;
    }

    public void setMedioPago(String medioPago) {
        this.medioPago = medioPago;
    }

    public String getEstado() {
        return estado;
    }

    public void setEstado(String estado) {
        this.estado = estado;
    }

    public String getNumeroOperacion() {
        return numeroOperacion;
    }

    public void setNumeroOperacion(String numeroOperacion) {
        this.numeroOperacion = numeroOperacion;
    }
}
