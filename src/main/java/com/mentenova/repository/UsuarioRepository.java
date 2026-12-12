package com.mentenova.repository;

import com.mentenova.entity.Usuario;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UsuarioRepository extends JpaRepository<Usuario, Long> {

    Optional<Usuario> findByCorreo(String correo);

    Optional<Usuario> findByCorreoIgnoreCase(String correo);

    boolean existsByCorreoIgnoreCase(String correo);

    boolean existsByCorreoIgnoreCaseAndIdNot(String correo, Long id);

    long countByRol_NombreAndActivoTrueAndIdNot(String rol, Long id);

    @Query(value = """
            select u from Usuario u join fetch u.rol r
             where u.correo <> :excluido
               and (:rol = '' or r.nombre = :rol)
               and (:todos = true or u.activo = :activo)
               and (lower(u.nombres) like :patron escape '\\' or lower(u.apellidos) like :patron escape '\\' or lower(u.correo) like :patron escape '\\'
                    or lower(concat(u.nombres, ' ', u.apellidos)) like :patron escape '\\')
            """,
            countQuery = """
            select count(u) from Usuario u join u.rol r
             where u.correo <> :excluido
               and (:rol = '' or r.nombre = :rol)
               and (:todos = true or u.activo = :activo)
               and (lower(u.nombres) like :patron escape '\\' or lower(u.apellidos) like :patron escape '\\' or lower(u.correo) like :patron escape '\\'
                    or lower(concat(u.nombres, ' ', u.apellidos)) like :patron escape '\\')
            """)
    Page<Usuario> buscar(@Param("patron") String patron, @Param("rol") String rol, @Param("todos") boolean todos,
                         @Param("activo") boolean activo, @Param("excluido") String excluido, Pageable pagina);

    @Query("""
            select r.nombre, count(u), sum(case when u.activo = true then 1 else 0 end)
              from Usuario u join u.rol r
             where u.correo <> :excluido
             group by r.nombre
            """)
    List<Object[]> contarPorRol(@Param("excluido") String excluido);
}