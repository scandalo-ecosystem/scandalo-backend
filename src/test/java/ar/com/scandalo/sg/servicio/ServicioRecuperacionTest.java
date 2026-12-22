package ar.com.scandalo.sg.servicio;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.ReglaContrasena;
import ar.com.scandalo.sg.repositorio.RepositorioIntentosIngreso;

/** Recuperación de la contraseña (CU-03, SG-4). */
@ExtendWith(MockitoExtension.class)
class ServicioRecuperacionTest {

	@Mock
	private ClienteAuth clienteAuth;

	@Mock
	private RepositorioIntentosIngreso intentos;

	@InjectMocks
	private ServicioRecuperacion servicio;

	@Test
	void sg4PideElEnlaceConElCorreoNormalizado() {
		servicio.recuperar("  Ana@Ejemplo.com ");

		verify(clienteAuth).recuperar("ana@ejemplo.com");
	}

	@Test
	void sg4UnaFallaDeSupabaseNoSeInformaParaNoRevelarCuentas() {
		doThrow(new ErrorDeNegocio(503, "x")).when(clienteAuth).recuperar(anyString());

		assertThatCode(() -> servicio.recuperar("ana@ejemplo.com")).doesNotThrowAnyException();
	}

	@Test
	void sg4CambiaLaContrasenaDesbloqueaYCierraLaSesionDeRecuperacion() {
		when(clienteAuth.cambiarContrasena("token", "Cocina2027")).thenReturn("Ana@Ejemplo.com");

		servicio.definirContrasena("token", "Cocina2027");

		verify(intentos).reiniciar("ana@ejemplo.com");
		verify(clienteAuth).salir("token");
	}

	@Test
	void sg4RechazaLaContrasenaQueNoCumpleLaRegla() {
		assertThatThrownBy(() -> servicio.definirContrasena("token", "cocinasinnumeros"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> {
				org.assertj.core.api.Assertions.assertThat(e.estado()).isEqualTo(400);
				org.assertj.core.api.Assertions.assertThat(e.detalles()).containsExactly(ReglaContrasena.FALTA_NUMERO);
			});
		verify(clienteAuth, never()).cambiarContrasena(anyString(), anyString());
	}

	@Test
	void sg4EnlaceVencidoNoDesbloquea() {
		when(clienteAuth.cambiarContrasena("viejo", "Cocina2027"))
			.thenThrow(new ErrorDeNegocio(401, ServicioRecuperacion.ENLACE_VENCIDO));

		assertThatThrownBy(() -> servicio.definirContrasena("viejo", "Cocina2027"))
			.hasMessage(ServicioRecuperacion.ENLACE_VENCIDO);
		verify(intentos, never()).reiniciar(anyString());
	}

}
