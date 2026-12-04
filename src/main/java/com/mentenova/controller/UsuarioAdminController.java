package com.mentenova.controller;

import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.usuario.UsuarioForm;
import com.mentenova.security.IntentosLoginService;
import com.mentenova.service.UsuarioAdminService;
import com.mentenova.service.UsuarioSesionService;
import com.mentenova.service.ValidacionUsuarioException;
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

@Controller
@RequestMapping("/admin")
@PreAuthorize("hasRole('ADMINISTRADOR')")
public class UsuarioAdminController {

    private final UsuarioAdminService usuarios;
    private final UsuarioSesionService usuarioSesionService;
    private final IntentosLoginService intentos;

    public UsuarioAdminController(UsuarioAdminService usuarios, UsuarioSesionService usuarioSesionService,
                                  IntentosLoginService intentos) {
        this.usuarios = usuarios;
        this.usuarioSesionService = usuarioSesionService;
        this.intentos = intentos;
    }

    @ModelAttribute("usuarioSesion")
    public UsuarioSesionDTO usuarioSesion(Authentication authentication) {
        return usuarioSesionService.requerir(authentication);
    }

    @GetMapping("/usuarios")
    public String listar(@RequestParam(value = "q", required = false) String q,
                         @RequestParam(value = "rol", required = false) String rol,
                         @RequestParam(value = "estado", required = false) String estado,
                         @RequestParam(value = "pagina", defaultValue = "1") int pagina,
                         @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO sesion,
                         Model model) {
        model.addAttribute("q", q == null || q.isBlank() ? null : q.strip());
        model.addAttribute("rol", rol == null || rol.isBlank() ? null : rol.strip().toUpperCase());
        model.addAttribute("estado", UsuarioAdminService.normalizarEstado(estado));
        model.addAttribute("roles", usuarios.rolesParaFiltro());
        model.addAttribute("resultado", usuarios.buscar(sesion, q, rol, estado, pagina));
        model.addAttribute("maxIntentos", intentos.maxIntentos());
        model.addAttribute("minutosBloqueo", intentos.minutosBloqueo());
        return "admin/usuarios";
    }

    @GetMapping("/usuarios/nuevo")
    public String nuevo(Model model) {
        UsuarioForm form = new UsuarioForm();
        form.setRol(UsuarioSesionDTO.RECEPCIONISTA);
        model.addAttribute("usuario", form);
        return formulario(model, null, true);
    }

    @PostMapping("/usuarios")
    public String crear(@ModelAttribute("usuario") UsuarioForm form, BindingResult result,
                        @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO sesion,
                        Model model, RedirectAttributes redirectAttributes) {
        try {
            usuarios.crear(sesion, form);
        } catch (ValidacionUsuarioException e) {
            rechazar(result, e);
            form.setPassword(null);
            return formulario(model, null, true);
        }
        redirectAttributes.addFlashAttribute("exito", "Usuario creado. Ya puede iniciar sesión con la contraseña asignada.");
        return "redirect:/admin/usuarios";
    }

    @GetMapping("/usuarios/{id}/editar")
    public String editar(@PathVariable Long id,
                         @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO sesion,
                         Model model) {
        model.addAttribute("usuario", usuarios.formulario(id));
        model.addAttribute("fila", usuarios.fila(sesion, id));
        return formulario(model, id, usuarios.fila(sesion, id).rolEditable());
    }

    @PostMapping("/usuarios/{id}")
    public String actualizar(@PathVariable Long id, @ModelAttribute("usuario") UsuarioForm form, BindingResult result,
                             @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO sesion,
                             Model model, RedirectAttributes redirectAttributes) {
        try {
            usuarios.actualizar(sesion, id, form);
        } catch (ValidacionUsuarioException e) {
            rechazar(result, e);
            model.addAttribute("fila", usuarios.fila(sesion, id));
            return formulario(model, id, usuarios.fila(sesion, id).rolEditable());
        }
        redirectAttributes.addFlashAttribute("exito", "Datos del usuario actualizados.");
        return "redirect:/admin/usuarios";
    }

    @PostMapping("/usuarios/{id}/estado")
    public String cambiarEstado(@PathVariable Long id, @RequestParam("activo") boolean activo,
                                @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO sesion,
                                RedirectAttributes redirectAttributes) {
        return ejecutar(redirectAttributes, activo ? "Usuario activado." : "Usuario desactivado: ya no puede iniciar sesión.",
                () -> usuarios.cambiarEstado(sesion, id, activo));
    }

    @PostMapping("/usuarios/{id}/clave")
    public String restablecerClave(@PathVariable Long id,
                                   @RequestParam(value = "password", required = false) String password,
                                   @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO sesion,
                                   RedirectAttributes redirectAttributes) {
        return ejecutar(redirectAttributes, "Contraseña restablecida. Entrégala al usuario por un medio seguro.",
                () -> usuarios.restablecerClave(sesion, id, password));
    }

    @PostMapping("/usuarios/{id}/desbloquear")
    public String desbloquear(@PathVariable Long id,
                              @ModelAttribute(name = "usuarioSesion", binding = false) UsuarioSesionDTO sesion,
                              RedirectAttributes redirectAttributes) {
        return ejecutar(redirectAttributes, "Bloqueo retirado: el usuario puede volver a intentar el ingreso.",
                () -> usuarios.desbloquear(sesion, id));
    }

    @GetMapping("/roles")
    public String roles(Model model) {
        model.addAttribute("roles", usuarios.resumenRoles());
        return "admin/roles";
    }

    private String formulario(Model model, Long id, boolean rolEditable) {
        model.addAttribute("idUsuario", id);
        model.addAttribute("rolEditable", rolEditable);
        model.addAttribute("rolesAsignables", usuarios.rolesAsignables());
        return "admin/usuario-form";
    }

    private static void rechazar(BindingResult result, ValidacionUsuarioException e) {
        e.getErrores().forEach((campo, mensaje) -> {
            if (ValidacionUsuarioException.GENERAL.equals(campo)) {
                result.reject("usuario", mensaje);
            } else {
                result.rejectValue(campo, "usuario", mensaje);
            }
        });
    }

    private static String ejecutar(RedirectAttributes redirectAttributes, String exito, Runnable accion) {
        try {
            accion.run();
            redirectAttributes.addFlashAttribute("exito", exito);
        } catch (ValidacionUsuarioException e) {
            redirectAttributes.addFlashAttribute("error", e.mensaje());
        }
        return "redirect:/admin/usuarios";
    }
}
