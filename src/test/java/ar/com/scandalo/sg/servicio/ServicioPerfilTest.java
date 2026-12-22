package ar.com.scandalo.sg.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.ReglaContrasena;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NegocioDelUsuario;
import ar.com.scandalo.sg.repositorio.RepositorioPerfil;
import ar.com.scandalo.sg.repositorio.RepositorioPerfil.DatosUsuario;
import ar.com.scandalo.sg.servicio.ClienteAuth.Sesion;

/** Perfil, contraseña y baja (CU-06, SG-7). */
@ExtendWith(MockitoExtension.class)
class ServicioPerfilTest {

	private static final UUID ID = UUID.randomUUID();

	private static final Instant ALTA = Instant.parse("2026-12-21T15:00:00Z");

	@Mock
	private RepositorioPerfil perfiles;

	@Mock
	private RepositorioNegocios negocios;

	@Mock
	private ServicioSesion sesiones;

	@Mock
	private ClienteAuth clienteAuth;

	@Mock
	private AdministradorCuentas cuentas;

	@InjectMocks
	private ServicioPerfil servicio;

	@BeforeEach
	void preparar() {
		lenient().when(perfiles.buscar(ID))
			.thenReturn(new DatosUsuario("Ana", "ana@ejemplo.com", null, ALTA, ALTA, true));
		lenient().when(negocios.delUsuario(ID))
			.thenReturn(List.of(new NegocioDelUsuario(UUID.randomUUID(), "Donato Resto", Rubro.BAR, null, Moneda.ARS,
					Plan.BASICO, Rol.DUENO),
					new NegocioDelUsuario(UUID.randomUUID(), "Donato Delivery", Rubro.BAR, null, Moneda.ARS, Plan.BASICO,
							Rol.ENCARGADO),
					new NegocioDelUsuario(UUID.randomUUID(), "Donato Bar", Rubro.BAR, null, Moneda.ARS, Plan.BASICO,
							Rol.COCINERO)));
	}

	private static void falla(org.assertj.core.api.ThrowableAssert.ThrowingCallable c, int estado, String mensaje) {
		assertThatThrownBy(c).hasMessage(mensaje)
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(estado));
	}

	@Test
	void sg7PerfilConNegociosYBloqueo() {
		when(perfiles.negociosComoUnicoDueno(ID)).thenReturn(List.of("Donato Resto"));

		ServicioPerfil.Perfil p = servicio.perfil(ID, java.util.List.of());

		assertThat(p.nombre()).isEqualTo("Ana");
		assertThat(p.recibeResumen()).isTrue();
		assertThat(p.negocios()).extracting(ServicioPerfil.NegocioDelPerfil::rol)
			.containsExactly(Rol.DUENO, Rol.ENCARGADO, Rol.COCINERO);
		assertThat(p.unicoDuenoDe()).containsExactly("Donato Resto");
	}

	@Test
	void sg7CambiaSoloElNombre() {
		servicio.modificar(ID, "  Ana Pérez ", null);

		verify(perfiles).cambiarNombre(ID, "Ana Pérez");
		verify(perfiles, never()).cambiarResumen(any(), org.mockito.ArgumentMatchers.anyBoolean());
	}

	@Test
	void cambiaSoloElResumen() {
		servicio.modificar(ID, null, false);

		verify(perfiles).cambiarResumen(ID, false);
		verify(perfiles, never()).cambiarNombre(any(), anyString());
	}

	@Test
	void sg7NombreVacioOLargoEs400() {
		falla(() -> servicio.modificar(ID, "  ", null), 400, ServicioPerfil.FALTA_NOMBRE);
		falla(() -> servicio.modificar(ID, "a".repeat(121), null), 400, ServicioNegocios.NOMBRE_LARGO);
		servicio.modificar(ID, "a".repeat(120), null);
		verify(perfiles).cambiarNombre(ID, "a".repeat(120));
	}

	@Test
	void sg7CambiaLaContrasenaConElTokenDeLaPersona() {
		when(sesiones.ingresar("ana@ejemplo.com", "Cocina2026"))
			.thenReturn(new Sesion("temporal", "r", ALTA, ID));

		servicio.cambiarContrasena(ID, "propio", "Cocina2026", "Cocina2027");

		verify(sesiones).salir("temporal");
		verify(clienteAuth).cambiarContrasena("propio", "Cocina2027");
	}

	@Test
	void sg7ContrasenaActualIncorrectaEs400YNoCambia() {
		when(sesiones.ingresar("ana@ejemplo.com", "Otra2026"))
			.thenThrow(new ErrorDeNegocio(401, ServicioSesion.CREDENCIALES_INCORRECTAS));

		falla(() -> servicio.cambiarContrasena(ID, "propio", "Otra2026", "Cocina2027"), 400,
				ServicioPerfil.CONTRASENA_ACTUAL_INCORRECTA);
		verifyNoInteractions(clienteAuth);
	}

	@Test
	void sg31ElBloqueoSeInformaIgualQueEnElIngreso() {
		when(sesiones.ingresar("ana@ejemplo.com", "Otra2026"))
			.thenThrow(new ErrorDeNegocio(423, ServicioSesion.INGRESO_BLOQUEADO));

		falla(() -> servicio.cambiarContrasena(ID, "propio", "Otra2026", "Cocina2027"), 423,
				ServicioSesion.INGRESO_BLOQUEADO);
	}

	@Test
	void sg1LaNuevaCumpleLaReglaAntesDeGastarUnIntento() {
		assertThatThrownBy(() -> servicio.cambiarContrasena(ID, "propio", "Cocina2026", "sinnumeros"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class,
					e -> assertThat(e.detalles()).containsExactly(ReglaContrasena.FALTA_NUMERO));
		verifyNoInteractions(sesiones);
	}

	@Test
	void sesionVencidaYContrasenaRepetidaAlCambiar() {
		when(sesiones.ingresar("ana@ejemplo.com", "Cocina2026"))
			.thenReturn(new Sesion("temporal", "r", ALTA, ID));
		when(clienteAuth.cambiarContrasena("propio", "Cocina2027"))
			.thenThrow(new ErrorDeNegocio(401, ServicioRecuperacion.ENLACE_VENCIDO))
			.thenThrow(new ErrorDeNegocio(400, ServicioRecuperacion.CONTRASENA_REPETIDA));

		falla(() -> servicio.cambiarContrasena(ID, "propio", "Cocina2026", "Cocina2027"), 401,
				ServicioPerfil.SESION_VENCIDA);
		falla(() -> servicio.cambiarContrasena(ID, "propio", "Cocina2026", "Cocina2027"), 400,
				ServicioRecuperacion.CONTRASENA_REPETIDA);
	}

	@Test
	void sg7DatosPersonalesConLosRolesEnPalabras() {
		ServicioPerfil.DatosPersonales d = servicio.datos(ID);

		assertThat(d.correo()).isEqualTo("ana@ejemplo.com");
		assertThat(d.fechaDeConsentimiento()).isEqualTo(ALTA);
		assertThat(d.negocios()).extracting(ServicioPerfil.NegocioDescargado::rol)
			.containsExactly("Dueño", "Encargado", "Cocinero");
	}

	@Test
	void sg7LaBajaPideElCorreoCorrecto() {
		falla(() -> servicio.eliminar(ID, "otra@ejemplo.com"), 400, ServicioPerfil.CORREO_NO_COINCIDE);
		verifyNoInteractions(cuentas);
	}

	@Test
	void sg7UnicoDuenoNoSePuedeDarDeBaja() {
		when(perfiles.negociosComoUnicoDueno(ID)).thenReturn(List.of("Donato Resto", "Donato Delivery"));

		falla(() -> servicio.eliminar(ID, "ana@ejemplo.com"), 409,
				"Sos el único Dueño de Donato Resto y Donato Delivery. Antes de eliminar la cuenta, asigná otro Dueño o eliminá esos negocios.");
		verify(perfiles, never()).anonimizar(any(), anyString());
		verifyNoInteractions(cuentas);
	}

	@Test
	void avisoConUnoYConTres() {
		assertThat(ServicioPerfil.avisoUnicoDueno(List.of("A"))).isEqualTo(
				"Sos el único Dueño de A. Antes de eliminar la cuenta, asigná otro Dueño o eliminá ese negocio.");
		assertThat(ServicioPerfil.avisoUnicoDueno(List.of("A", "B", "C"))).contains("de A, B y C.");
	}

	@Test
	void sg7BajaConfirmada() {
		when(perfiles.negociosComoUnicoDueno(ID)).thenReturn(List.of());

		servicio.eliminar(ID, " Ana@Ejemplo.com ");

		verify(perfiles).bloquearDuenos(ID);
		verify(perfiles).anonimizar(ID, "ana@ejemplo.com");
		verify(cuentas).eliminar(ID);
	}

}
