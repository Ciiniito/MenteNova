package com.mentenova.controller;

import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.pago.FiltroPagoDTO;
import com.mentenova.dto.pago.PagoForm;
import com.mentenova.service.PagoService;
import com.mentenova.service.UsuarioSesionService;
import com.mentenova.service.ValidacionPagoException;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;

@Controller
@PreAuthorize("hasAnyRole('ADMINISTRADOR', 'RECEPCIONISTA')")
public class PagoController {

    private final PagoService pagoService;
    private final UsuarioSesionService usuarioSesionService;

    public PagoController(PagoService pagoService, UsuarioSesionService usuarioSesionService) {
        this.pagoService = pagoService;
        this.usuarioSesionService = usuarioSesionService;
    }

    @ModelAttribute("usuarioSesion")
    public UsuarioSesionDTO usuarioSesion(Authentication authentication) {
        return usuarioSesionService.requerir(authentication);
    }

    @GetMapping("/pagos")
    public String listar(@RequestParam(value = "desde", required = false)
                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                         @RequestParam(value = "hasta", required = false)
                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
                         @RequestParam(value = "estado", required = false) String estado,
                         @RequestParam(value = "medio", required = false) String medio,
                         @RequestParam(value = "paciente", required = false) String paciente,
                         @RequestParam(value = "pagina", defaultValue = "1") int pagina,
                         Model model) {
        FiltroPagoDTO filtro = pagoService.filtro(desde, hasta, estado, medio, paciente);
        model.addAttribute("filtro", filtro);
        model.addAttribute("paciente", paciente == null || paciente.isBlank() ? null : paciente.strip());
        model.addAttribute("medios", pagoService.medios());
        model.addAttribute("estados", pagoService.estados());
        model.addAttribute("totales", pagoService.totales(filtro));
        model.addAttribute("resultado", pagoService.buscar(filtro, pagina));
        return "pagos/index";
    }

    @PostMapping("/citas/{idCita}/pagos")
    public String registrar(@PathVariable Long idCita,
                            @Valid @ModelAttribute("pago") PagoForm form,
                            BindingResult result,
                            @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                            RedirectAttributes redirectAttributes) {
        if (result.hasErrors()) {
            redirectAttributes.addFlashAttribute("errorPago", primerError(result));
            redirectAttributes.addFlashAttribute("pago", form);
            return "redirect:/citas/" + idCita + "#pagos";
        }
        try {
            pagoService.registrar(usuario, idCita, form);
            redirectAttributes.addFlashAttribute("exito", "Pago registrado.");
        } catch (ValidacionPagoException e) {
            redirectAttributes.addFlashAttribute("errorPago", e.mensaje());
            redirectAttributes.addFlashAttribute("pago", form);
        }
        return "redirect:/citas/" + idCita + "#pagos";
    }

    @PostMapping("/pagos/{id}/cobrar")
    public String cobrar(@PathVariable Long id,
                         @RequestParam("idCita") Long idCita,
                         @RequestParam(value = "numeroOperacion", required = false) String numeroOperacion,
                         @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                         RedirectAttributes redirectAttributes) {
        try {
            Long cita = pagoService.confirmar(usuario, id, numeroOperacion);
            redirectAttributes.addFlashAttribute("exito", "Pago cobrado.");
            return "redirect:/citas/" + cita + "#pagos";
        } catch (ValidacionPagoException e) {
            redirectAttributes.addFlashAttribute("errorPago", e.mensaje());
            return "redirect:/citas/" + idCita + "#pagos";
        }
    }

    @PostMapping("/pagos/{id}/anular")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public String anular(@PathVariable Long id,
                         @RequestParam("idCita") Long idCita,
                         @RequestParam(value = "motivo", required = false) String motivo,
                         @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                         RedirectAttributes redirectAttributes) {
        try {
            Long cita = pagoService.anular(usuario, id, motivo);
            redirectAttributes.addFlashAttribute("exito", "Pago anulado. El motivo quedó en la auditoría.");
            return "redirect:/citas/" + cita + "#pagos";
        } catch (ValidacionPagoException e) {
            redirectAttributes.addFlashAttribute("errorPago", e.mensaje());
            return "redirect:/citas/" + idCita + "#pagos";
        }
    }

    private static String primerError(BindingResult result) {
        FieldError error = result.getFieldError();
        if (error == null) {
            return "Revisa los datos del pago.";
        }
        if (error.isBindingFailure()) {
            return "monto".equals(error.getField()) ? "El monto debe ser un número, por ejemplo 150.00."
                    : "Revisa el campo " + error.getField() + ".";
        }
        return error.getDefaultMessage();
    }
}
