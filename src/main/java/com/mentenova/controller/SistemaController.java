package com.mentenova.controller;

import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.monitoreo.PanelMonitoreoService;
import com.mentenova.tareas.EjecucionTarea;
import com.mentenova.tareas.EjecutorTareas;
import com.mentenova.tareas.TareasProgramadas;
import com.mentenova.service.UsuarioSesionService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/sistema")
@PreAuthorize("hasRole('ADMINISTRADOR')")
public class SistemaController {

    private final PanelMonitoreoService monitoreo;
    private final EjecutorTareas ejecutor;
    private final UsuarioSesionService usuarioSesionService;

    public SistemaController(PanelMonitoreoService monitoreo, EjecutorTareas ejecutor,
                             UsuarioSesionService usuarioSesionService) {
        this.monitoreo = monitoreo;
        this.ejecutor = ejecutor;
        this.usuarioSesionService = usuarioSesionService;
    }

    @ModelAttribute("usuarioSesion")
    public UsuarioSesionDTO usuarioSesion(Authentication authentication) {
        return usuarioSesionService.requerir(authentication);
    }

    @GetMapping
    public String panel(Model model) {
        model.addAttribute("panel", monitoreo.construir());
        return "admin/sistema";
    }

    @PostMapping("/tareas/{tarea}/ejecutar")
    public String ejecutar(@PathVariable String tarea,
                           @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO usuario,
                           RedirectAttributes redirectAttributes) {
        if (!TareasProgramadas.TAREAS.contains(tarea)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tarea desconocida.");
        }
        EjecucionTarea resultado = ejecutor.ejecutar(tarea, "manual (usuario " + usuario.idUsuario() + ")");
        redirectAttributes.addFlashAttribute(resultado.exito() ? "exito" : "error",
                "Tarea " + tarea + (resultado.exito() ? " ejecutada en " : " falló tras ") + resultado.duracionMs()
                        + " ms: " + resultado.detalle());
        return "redirect:/admin/sistema";
    }
}
