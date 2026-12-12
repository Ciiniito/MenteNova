package com.mentenova.controller;

import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.cita.CitaDetalleDTO;
import com.mentenova.dto.cita.CitaVistaDTO;
import com.mentenova.dto.cita.RegistrarCitaDTO;
import com.mentenova.dto.cita.ReprogramarCitaDTO;
import com.mentenova.dto.pago.PagoForm;
import com.mentenova.entity.Modalidad;
import com.mentenova.service.CitaService;
import com.mentenova.service.PagoService;
import com.mentenova.service.UsuarioSesionService;
import com.mentenova.service.ValidacionCitaException;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;

@Controller
@RequestMapping("/citas")
@PreAuthorize("hasAnyRole('ADMINISTRADOR', 'RECEPCIONISTA')")
public class CitaController {

    private static final Locale IDIOMA = Locale.forLanguageTag("es-PE");

    private final CitaService citaService;
    private final PagoService pagoService;
    private final UsuarioSesionService usuarioSesionService;
    private final Clock reloj;

    @Value("${app.pagos.tarifa-presencial:150.00}")
    private BigDecimal tarifaPresencial = new BigDecimal("150.00");

    @Value("${app.pagos.tarifa-virtual:120.00}")
    private BigDecimal tarifaVirtual = new BigDecimal("120.00");

    public CitaController(CitaService citaService, PagoService pagoService, UsuarioSesionService usuarioSesionService,
                          Clock reloj) {
        this.citaService = citaService;
        this.pagoService = pagoService;
        this.usuarioSesionService = usuarioSesionService;
        this.reloj = reloj;
    }

    @ModelAttribute("usuarioSesion")
    public UsuarioSesionDTO usuarioSesion(Authentication authentication) {
        return usuarioSesionService.requerir(authentication);
    }

    @GetMapping
    public String listarCitas(@RequestParam(value = "fecha", required = false)
                              @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha,
                              @RequestParam(value = "estado", required = false) String estado,
                              @RequestParam(value = "paciente", required = false) String paciente,
                              @RequestParam(value = "pagina", defaultValue = "1") int pagina,
                              @RequestParam(value = "registrada", required = false) Long registrada,
                              Model model) {
        model.addAttribute("fecha", fecha);
        model.addAttribute("estado", citaService.normalizarEstado(estado));
        model.addAttribute("paciente", paciente == null || paciente.isBlank() ? null : paciente.strip());
        model.addAttribute("registrada", registrada);
        model.addAttribute("estados", citaService.estados());
        model.addAttribute("resultado", citaService.buscar(fecha, estado, paciente, pagina));
        return "citas/index";
    }

    @GetMapping("/nueva")
    public String nuevaCita(Model model) {
        model.addAttribute("cita", new RegistrarCitaDTO());
        prepararFormulario(model);
        return "citas/registrar";
    }

    @PostMapping
    public String registrar(@Valid @ModelAttribute("cita") RegistrarCitaDTO form,
                            BindingResult result,
                            @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                            Model model,
                            RedirectAttributes redirectAttributes) {
        if (!result.hasErrors()) {
            try {
                Long id = citaService.registrar(usuario, form);
                redirectAttributes.addFlashAttribute("exito", "Cita registrada correctamente. Queda pendiente de confirmación.");
                return "redirect:" + UriComponentsBuilder.fromPath("/citas")
                        .queryParam("fecha", form.getFecha())
                        .queryParam("registrada", id)
                        .toUriString();
            } catch (ValidacionCitaException e) {
                rechazar(result, e);
            }
        }
        prepararFormulario(model);
        return "citas/registrar";
    }

    @GetMapping("/{id}")
    public String detalle(@PathVariable Long id,
                          @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                          Model model) {
        CitaVistaDTO vista = citaService.detalle(usuario, id);
        model.addAttribute("vista", vista);
        if (!model.containsAttribute("pago")) {
            PagoForm pago = new PagoForm();
            pago.setMonto(Modalidad.VIRTUAL.name().equals(vista.cita().modalidad()) ? tarifaVirtual : tarifaPresencial);
            model.addAttribute("pago", pago);
        }
        model.addAttribute("medios", pagoService.medios());
        model.addAttribute("idioma", IDIOMA);
        return "citas/detalle";
    }

    @PostMapping("/{id}/confirmar")
    public String confirmar(@PathVariable Long id,
                            @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                            RedirectAttributes redirectAttributes) {
        return ejecutar(id, redirectAttributes, "Cita confirmada.", () -> citaService.confirmar(usuario, id));
    }

    @PostMapping("/{id}/cancelar")
    public String cancelar(@PathVariable Long id,
                           @RequestParam(value = "motivo", required = false) String motivo,
                           @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                           RedirectAttributes redirectAttributes) {
        return ejecutar(id, redirectAttributes, "Cita cancelada. Los cobros pendientes se anularon.",
                () -> citaService.cancelar(usuario, id, motivo));
    }

    @PostMapping("/{id}/atencion")
    public String registrarAtencion(@PathVariable Long id,
                                    @RequestParam("asistio") boolean asistio,
                                    @RequestParam(value = "observacion", required = false) String observacion,
                                    @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                                    RedirectAttributes redirectAttributes) {
        return ejecutar(id, redirectAttributes, asistio ? "Atención registrada." : "Inasistencia registrada.",
                () -> citaService.registrarAtencion(usuario, id, asistio, observacion));
    }

    @PostMapping("/{id}/atencion/corregir")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public String corregirAtencion(@PathVariable Long id,
                                   @RequestParam("asistio") boolean asistio,
                                   @RequestParam(value = "motivo", required = false) String motivo,
                                   @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                                   RedirectAttributes redirectAttributes) {
        return ejecutar(id, redirectAttributes, "Asistencia corregida y registrada en el historial.",
                () -> citaService.corregirAtencion(usuario, id, asistio, motivo));
    }

    @GetMapping("/{id}/reprogramar")
    public String formularioReprogramar(@PathVariable Long id,
                                        @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                                        Model model) {
        CitaVistaDTO vista = citaService.detalle(usuario, id);
        if (!vista.acciones().reprogramar()) {
            return "redirect:/citas/" + id;
        }
        CitaDetalleDTO cita = vista.cita();
        ReprogramarCitaDTO form = new ReprogramarCitaDTO();
        form.setModalidad(Modalidad.valueOf(cita.modalidad()));
        model.addAttribute("reprogramacion", form);
        model.addAttribute("vista", vista);
        model.addAttribute("hoy", LocalDate.now(reloj));
        return "citas/reprogramar";
    }

    @PostMapping("/{id}/reprogramar")
    public String reprogramar(@PathVariable Long id,
                              @Valid @ModelAttribute("reprogramacion") ReprogramarCitaDTO form,
                              BindingResult result,
                              @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                              Model model,
                              RedirectAttributes redirectAttributes) {
        if (!result.hasErrors()) {
            try {
                Long nueva = citaService.reprogramar(usuario, id, form);
                redirectAttributes.addFlashAttribute("exito",
                        "Cita reprogramada. La cita #" + id + " quedó como reprogramada y esta es la nueva cita.");
                return "redirect:/citas/" + nueva;
            } catch (ValidacionCitaException e) {
                rechazar(result, e);
            }
        }
        model.addAttribute("vista", citaService.detalle(usuario, id));
        model.addAttribute("hoy", LocalDate.now(reloj));
        return "citas/reprogramar";
    }

    private String ejecutar(Long id, RedirectAttributes redirectAttributes, String exito, Runnable accion) {
        try {
            accion.run();
            redirectAttributes.addFlashAttribute("exito", exito);
        } catch (ValidacionCitaException e) {
            redirectAttributes.addFlashAttribute("error", e.getErrores().values().iterator().next());
        }
        return "redirect:/citas/" + id;
    }

    private static void rechazar(BindingResult result, ValidacionCitaException e) {
        e.getErrores().forEach((campo, mensaje) -> {
            if (ValidacionCitaException.GENERAL.equals(campo)) {
                result.reject(campo, mensaje);
            } else {
                result.rejectValue(campo, "invalido", mensaje);
            }
        });
    }

    private void prepararFormulario(Model model) {
        model.addAttribute("pacientes", citaService.pacientes());
        model.addAttribute("psicologos", citaService.psicologos());
        model.addAttribute("hoy", LocalDate.now(reloj));
    }
}
