package com.mentenova.controller;

import com.mentenova.dto.PaginaDTO;
import com.mentenova.dto.UsuarioSesionDTO;
import com.mentenova.dto.auditoria.AuditoriaFilaDTO;
import com.mentenova.dto.auditoria.FiltroAuditoriaDTO;
import com.mentenova.repository.AuditoriaRepository;
import com.mentenova.service.UsuarioSesionService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

@Controller
@RequestMapping("/admin/auditoria")
@PreAuthorize("hasRole('ADMINISTRADOR')")
public class AuditoriaController {

    static final int TAMANO_PAGINA = 25;
    static final List<String> ACCIONES = List.of("INSERT", "UPDATE", "DELETE", "LOGIN", "CAMBIO_ESTADO");

    private final AuditoriaRepository auditoria;
    private final UsuarioSesionService usuarioSesionService;
    private final Clock reloj;

    public AuditoriaController(AuditoriaRepository auditoria, UsuarioSesionService usuarioSesionService, Clock reloj) {
        this.auditoria = auditoria;
        this.usuarioSesionService = usuarioSesionService;
        this.reloj = reloj;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public String listar(@RequestParam(value = "desde", required = false)
                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                         @RequestParam(value = "hasta", required = false)
                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
                         @RequestParam(value = "entidad", required = false) String entidad,
                         @RequestParam(value = "accion", required = false) String accion,
                         @RequestParam(value = "idEntidad", required = false) Long idEntidad,
                         @RequestParam(value = "pagina", defaultValue = "1") int pagina,
                         Authentication authentication,
                         Model model) {
        UsuarioSesionDTO usuario = usuarioSesionService.requerir(authentication);
        LocalDate hoy = LocalDate.now(reloj);
        List<String> entidades = auditoria.entidades();
        FiltroAuditoriaDTO filtro = new FiltroAuditoriaDTO(
                desde == null ? hoy.minusDays(7) : desde,
                hasta == null ? hoy : hasta,
                entidad != null && entidades.contains(entidad) ? entidad : null,
                accion != null && ACCIONES.contains(accion) ? accion : null,
                idEntidad);
        long total = auditoria.contar(filtro);
        int totalPaginas = (int) Math.max(1, (total + TAMANO_PAGINA - 1) / TAMANO_PAGINA);
        int actual = Math.min(Math.max(1, pagina), totalPaginas);
        PaginaDTO<AuditoriaFilaDTO> resultado = PaginaDTO.de(
                auditoria.listar(filtro, TAMANO_PAGINA, (actual - 1) * TAMANO_PAGINA), actual, TAMANO_PAGINA, total);

        model.addAttribute("usuarioSesion", usuario);
        model.addAttribute("filtro", filtro);
        model.addAttribute("entidades", entidades);
        model.addAttribute("acciones", ACCIONES);
        model.addAttribute("resultado", resultado);
        return "admin/auditoria";
    }
}
