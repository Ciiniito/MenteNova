package com.mentenova.security;

import com.mentenova.entity.Usuario;
import com.mentenova.repository.UsuarioRepository;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Collections;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    private final UsuarioRepository usuarioRepository;
    private final IntentosLoginService intentos;

    public CustomUserDetailsService(UsuarioRepository usuarioRepository, IntentosLoginService intentos) {
        this.usuarioRepository = usuarioRepository;
        this.intentos = intentos;
    }

    @Override
    public UserDetails loadUserByUsername(String correo) throws UsernameNotFoundException {
        Usuario usuario = usuarioRepository.findByCorreoIgnoreCase(correo == null ? "" : correo.strip())
                .orElseThrow(() -> new UsernameNotFoundException("Usuario no encontrado"));

        if (!Boolean.TRUE.equals(usuario.getActivo())) {
            throw new UsernameNotFoundException("Cuenta desactivada");
        }

        boolean desbloqueada = !intentos.estaBloqueado(usuario.getCorreo());
        return new User(
                usuario.getCorreo(),
                usuario.getPasswordHash(),
                true, true, true, desbloqueada,
                Collections.singletonList(new SimpleGrantedAuthority("ROLE_" + usuario.getRol().getNombre()))
        );
    }
}