package com.mentenova.service;

import com.mentenova.dto.ConsultaDisponibilidadDTO;
import com.mentenova.dto.TramoHorario;
import com.mentenova.entity.Disponibilidad;
import com.mentenova.entity.ExcepcionDisponibilidad;
import com.mentenova.entity.Modalidad;
import com.mentenova.entity.Psicologo;
import com.mentenova.entity.TipoExcepcion;
import com.mentenova.entity.Usuario;
import com.mentenova.repository.AgendaRepository;
import com.mentenova.repository.DisponibilidadRepository;
import com.mentenova.repository.ExcepcionDisponibilidadRepository;
import com.mentenova.repository.PsicologoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DisponibilidadServiceTest {

    private static final LocalDate LUNES = LocalDate.of(2027, 1, 11);
    private static final Long ID = 1L;

    @Mock
    private AccesoPsicologoService acceso;

    @Mock
    private PsicologoRepository psicologos;

    @Mock
    private DisponibilidadRepository horarios;

    @Mock
    private ExcepcionDisponibilidadRepository excepciones;

    @Mock
    private AgendaRepository agenda;

    private DisponibilidadService servicio;
    private Psicologo psicologo;

    @BeforeEach
    void crearServicio() {
        servicio = new DisponibilidadService(acceso, psicologos, horarios, excepciones, agenda);
        Usuario usuario = new Usuario();
        usuario.setActivo(true);
        psicologo = new Psicologo();
        psicologo.setId(ID);
        psicologo.setActivo(true);
        psicologo.setUsuario(usuario);
        lenient().when(acceso.consultar(ID)).thenReturn(psicologo);
        lenient().when(horarios.findByPsicologo_IdOrderByDiaSemanaAscHoraInicioAsc(ID)).thenReturn(List.of(
                horario(1, "09:00", "14:00", Modalidad.PRESENCIAL, true),
                horario(1, "15:00", "20:00", Modalidad.VIRTUAL, true),
                horario(2, "09:00", "14:00", Modalidad.PRESENCIAL, true),
                horario(1, "07:00", "08:00", Modalidad.PRESENCIAL, false)));
        lenient().when(excepciones.findByPsicologo_IdAndFecha(ID, LUNES)).thenReturn(List.of());
        lenient().when(agenda.ocupaciones(ID, LUNES)).thenReturn(List.of());
    }

    @Test
    void devuelveSoloLasFranjasActivasDelDiaYModalidad() {
        ConsultaDisponibilidadDTO consulta = servicio.consultar(ID, LUNES, Modalidad.PRESENCIAL, null);

        assertThat(consulta.intervalos()).containsExactly(tramo("09:00", "14:00"));
    }

    @Test
    void unBloqueoQuitaTiempoDeLaFranja() {
        when(excepciones.findByPsicologo_IdAndFecha(ID, LUNES))
                .thenReturn(List.of(excepcion("11:00", "12:00", TipoExcepcion.BLOQUEO)));

        ConsultaDisponibilidadDTO consulta = servicio.consultar(ID, LUNES, Modalidad.PRESENCIAL, null);

        assertThat(consulta.intervalos()).containsExactly(tramo("09:00", "11:00"), tramo("12:00", "14:00"));
    }

    @Test
    void unaHabilitacionAgregaTiempoFueraDelHorarioHabitual() {
        when(excepciones.findByPsicologo_IdAndFecha(ID, LUNES))
                .thenReturn(List.of(excepcion("14:00", "15:00", TipoExcepcion.HABILITACION)));

        ConsultaDisponibilidadDTO consulta = servicio.consultar(ID, LUNES, Modalidad.PRESENCIAL, null);

        assertThat(consulta.intervalos()).containsExactly(tramo("09:00", "15:00"));
    }

    @Test
    void lasCitasActivasOcupanAlProfesionalEnCualquierModalidad() {
        when(agenda.ocupaciones(ID, LUNES)).thenReturn(List.of(tramo("09:00", "10:00")));

        ConsultaDisponibilidadDTO consulta = servicio.consultar(ID, LUNES, Modalidad.PRESENCIAL, null);

        assertThat(consulta.intervalos()).containsExactly(tramo("10:00", "14:00"));
    }

    @Test
    void unPsicologoInactivoNoTieneDisponibilidad() {
        psicologo.setActivo(false);

        assertThat(servicio.consultar(ID, LUNES, Modalidad.PRESENCIAL, null).intervalos()).isEmpty();
    }

    @Test
    void reservaDentroDeUnaFranjaLibreEsValida() {
        when(psicologos.bloquearPorId(ID)).thenReturn(Optional.of(psicologo));

        assertThatCode(() -> servicio.validarParaReserva(ID, LUNES, LocalTime.of(10, 0), LocalTime.of(11, 0),
                Modalidad.PRESENCIAL)).doesNotThrowAnyException();
    }

    @Test
    void rechazaUnaReservaQueSaleDeLaDisponibilidad() {
        when(psicologos.bloquearPorId(ID)).thenReturn(Optional.of(psicologo));

        assertThatThrownBy(() -> servicio.validarParaReserva(ID, LUNES, LocalTime.of(13, 30), LocalTime.of(14, 30),
                Modalidad.PRESENCIAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("El intervalo solicitado ya no está disponible.");
    }

    @Test
    void rechazaUnaReservaEnUnHorarioBloqueado() {
        when(psicologos.bloquearPorId(ID)).thenReturn(Optional.of(psicologo));
        when(excepciones.findByPsicologo_IdAndFecha(ID, LUNES))
                .thenReturn(List.of(excepcion("09:00", "14:00", TipoExcepcion.BLOQUEO)));

        assertThatThrownBy(() -> servicio.validarParaReserva(ID, LUNES, LocalTime.of(9, 0), LocalTime.of(10, 0),
                Modalidad.PRESENCIAL))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rechazaUnaReservaQueSeCruzaConOtraCita() {
        when(psicologos.bloquearPorId(ID)).thenReturn(Optional.of(psicologo));
        when(agenda.ocupaciones(ID, LUNES)).thenReturn(List.of(tramo("10:00", "11:00")));

        assertThatThrownBy(() -> servicio.validarParaReserva(ID, LUNES, LocalTime.of(10, 30), LocalTime.of(11, 30),
                Modalidad.PRESENCIAL))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rechazaHorasInvertidas() {
        when(psicologos.bloquearPorId(ID)).thenReturn(Optional.of(psicologo));

        assertThatThrownBy(() -> servicio.validarParaReserva(ID, LUNES, LocalTime.of(11, 0), LocalTime.of(10, 0),
                Modalidad.PRESENCIAL))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("La hora de fin debe ser posterior al inicio.");
    }

    private Disponibilidad horario(int dia, String inicio, String fin, Modalidad modalidad, boolean activo) {
        Disponibilidad horario = new Disponibilidad();
        horario.setPsicologo(psicologo);
        horario.setDiaSemana((short) dia);
        horario.setHoraInicio(LocalTime.parse(inicio));
        horario.setHoraFin(LocalTime.parse(fin));
        horario.setModalidad(modalidad);
        horario.setActivo(activo);
        return horario;
    }

    private ExcepcionDisponibilidad excepcion(String inicio, String fin, TipoExcepcion tipo) {
        ExcepcionDisponibilidad excepcion = new ExcepcionDisponibilidad();
        excepcion.setPsicologo(psicologo);
        excepcion.setFecha(LUNES);
        excepcion.setHoraInicio(LocalTime.parse(inicio));
        excepcion.setHoraFin(LocalTime.parse(fin));
        excepcion.setTipo(tipo);
        return excepcion;
    }

    private static TramoHorario tramo(String inicio, String fin) {
        return new TramoHorario(LocalTime.parse(inicio), LocalTime.parse(fin));
    }
}
