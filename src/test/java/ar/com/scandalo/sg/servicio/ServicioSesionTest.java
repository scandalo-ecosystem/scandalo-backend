package ar.com.scandalo.sg.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.RegistroIntentos;
import ar.com.scandalo.sg.repositorio.RepositorioIntentosIngreso;
import ar.com.scandalo.sg.servicio.ClienteAuth.Ingreso;
import ar.com.scandalo.sg.servicio.ClienteAuth.Resultado;
import ar.com.scandalo.sg.servicio.ClienteAuth.Sesion;

/** Ingreso con correo y bloqueo por intentos (CU-02, SG-3, SG-3.1, SG-3.2, CP-01.1 a CP-01.6). */
@ExtendWith(MockitoExtension.class)
class ServicioSesionTest {

	private static final Instant AHORA = Instant.parse("2026-12-21T21:20:00Z");

	private static final String CORREO = "ana@ejemplo.com";

	private static final Sesion SESION = new Sesion("acceso", "renovar", AHORA.plusSeconds(3600), UUID.randomUUID());

	@Mock
	private ClienteAuth clienteAuth;

	@Mock
	private RepositorioIntentosIngreso intentos;

	private ServicioSesion servicio;

	@BeforeEach
	void preparar() {
		servicio = new ServicioSesion(clienteAuth, intentos, Clock.fixed(AHORA, ZoneOffset.UTC));
	}

	private void contador(int fallidos, Instant bloqueadoHasta) {
		when(intentos.bloquearFila(CORREO)).thenReturn(new RegistroIntentos(fallidos, bloqueadoHasta));
	}

	@Test
	void cp0101CorrectoDevuelveLaSesionYDejaElContadorEn0() {
		contador(0, null);
		when(clienteAuth.ingresar(CORREO, "Cocina2026")).thenReturn(new Ingreso(Resultado.CORRECTO, SESION));

		assertThat(servicio.ingresar(" Ana@Ejemplo.com ", "Cocina2026")).isEqualTo(SESION);
		verify(intentos).guardar(CORREO, RegistroIntentos.nuevo(), AHORA);
	}

	@Test
	void cp0102ClaveIncorrectaSumaUnIntento() {
		contador(0, null);
		when(clienteAuth.ingresar(CORREO, "mal")).thenReturn(new Ingreso(Resultado.CREDENCIALES_INVALIDAS, null));

		assertThatThrownBy(() -> servicio.ingresar(CORREO, "mal"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(401))
			.hasMessage("Correo o contraseña incorrectos.");
		verify(intentos).guardar(CORREO, new RegistroIntentos(1, null), AHORA);
	}

	@Test
	void cp0103CuatroFallidosYDespuesCorrectoVuelveA0() {
		contador(4, null);
		when(clienteAuth.ingresar(CORREO, "Cocina2026")).thenReturn(new Ingreso(Resultado.CORRECTO, SESION));

		assertThat(servicio.ingresar(CORREO, "Cocina2026")).isEqualTo(SESION);
		verify(intentos).guardar(CORREO, RegistroIntentos.nuevo(), AHORA);
	}

	@Test
	void cp0104QuintoFallidoBloquea15MinutosEInformaLaHora() {
		contador(4, null);
		when(clienteAuth.ingresar(CORREO, "mal")).thenReturn(new Ingreso(Resultado.CREDENCIALES_INVALIDAS, null));
		Instant hasta = AHORA.plus(Duration.ofMinutes(15));

		assertThatThrownBy(() -> servicio.ingresar(CORREO, "mal")).isInstanceOfSatisfying(ErrorDeNegocio.class, e -> {
			assertThat(e.estado()).isEqualTo(423);
			assertThat(e.getMessage()).isEqualTo(ServicioSesion.INGRESO_BLOQUEADO);
			assertThat(e.detalles()).containsExactly(hasta.toString());
		});
		verify(intentos).guardar(CORREO, new RegistroIntentos(5, hasta), AHORA);
	}

	@Test
	void cp0104BloqueadoRechazaAunConLaClaveCorrectaSinConsultarASupabase() {
		contador(5, AHORA.plusSeconds(600));

		assertThatThrownBy(() -> servicio.ingresar(CORREO, "Cocina2026"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(423));
		verify(clienteAuth, never()).ingresar(anyString(), anyString());
	}

	@Test
	void cp0105A15MinutosDelBloqueoIngresa() {
		contador(5, AHORA);
		when(clienteAuth.ingresar(CORREO, "Cocina2026")).thenReturn(new Ingreso(Resultado.CORRECTO, SESION));

		assertThat(servicio.ingresar(CORREO, "Cocina2026")).isEqualTo(SESION);
		verify(intentos).guardar(CORREO, RegistroIntentos.nuevo(), AHORA);
	}

	@Test
	void cp0106CuentaSinVerificarNoCuentaIntento() {
		contador(2, null);
		when(clienteAuth.ingresar(CORREO, "Cocina2026")).thenReturn(new Ingreso(Resultado.SIN_VERIFICAR, null));

		assertThatThrownBy(() -> servicio.ingresar(CORREO, "Cocina2026"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> {
				assertThat(e.estado()).isEqualTo(403);
				assertThat(e.detalles()).containsExactly(ServicioSesion.CODIGO_SIN_VERIFICAR);
			});
		verify(intentos).guardar(CORREO, new RegistroIntentos(2, null), AHORA);
	}

	@Test
	void delegaRenovarReenviarYSalir() {
		when(clienteAuth.renovar("renovar")).thenReturn(SESION);

		assertThat(servicio.renovar("renovar")).isEqualTo(SESION);
		servicio.reenviarVerificacion(" Ana@Ejemplo.com");
		servicio.salir("acceso");

		verify(clienteAuth).reenviarVerificacion(CORREO);
		verify(clienteAuth).salir("acceso");
	}

}
