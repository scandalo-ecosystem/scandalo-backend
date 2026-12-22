package ar.com.scandalo.sg.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.seguridad.Consentimientos;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios.Usuario;

/** GET /me: usuario autenticado y fila faltante (diseño de ingreso-con-correo, decisión 5). */
@ExtendWith(MockitoExtension.class)
class ServicioUsuariosTest {

	private static final UUID ID = UUID.randomUUID();

	private static final Instant AHORA = Instant.parse("2026-12-21T21:20:00Z");

	private static final Map<String, Object> CONSENTIMIENTO = Map.of("consentimiento_at", AHORA.toString());

	private static final String FOTO = "https://lh3.googleusercontent.com/a/foto";

	@Mock
	private RepositorioUsuarios usuarios;

	private ServicioUsuarios servicio;

	@BeforeEach
	void preparar() {
		servicio = new ServicioUsuarios(usuarios);
	}

	@Test
	void devuelveElUsuarioGuardado() {
		Usuario ana = new Usuario(ID, "ana@ejemplo.com", "Ana", null);
		when(usuarios.buscar(ID)).thenReturn(Optional.of(ana));

		assertThat(servicio.actual(ID, "ana@ejemplo.com", Map.of())).isEqualTo(ana);
		verify(usuarios, never()).insertar(any(), anyString(), anyString(), any());
	}

	@Test
	void creaLaFilaFaltanteConLosMetadatosDelRegistro() {
		when(usuarios.buscar(ID)).thenReturn(Optional.empty())
			.thenReturn(Optional.of(new Usuario(ID, "ana@ejemplo.com", "Ana Pérez", null)));

		Usuario u = servicio.actual(ID, "Ana@Ejemplo.com",
				Map.of("nombre", "Ana Pérez", "consentimiento_at", "2026-12-21T15:00:00Z"));

		assertThat(u).isEqualTo(new Usuario(ID, "ana@ejemplo.com", "Ana Pérez", null));
		verify(usuarios).insertar(ID, "ana@ejemplo.com", "Ana Pérez", Instant.parse("2026-12-21T15:00:00Z"));
	}

	@Test
	void sinNombreUsaLaParteDelCorreo() {
		when(usuarios.buscar(ID)).thenReturn(Optional.empty())
			.thenReturn(Optional.of(new Usuario(ID, "ana@ejemplo.com", "ana", null)));

		assertThat(servicio.actual(ID, "ana@ejemplo.com", CONSENTIMIENTO).nombre()).isEqualTo("ana");
		verify(usuarios).insertar(ID, "ana@ejemplo.com", "ana", AHORA);
	}

	@Test
	void sinConsentimientoNoCreaElUsuario() {
		when(usuarios.buscar(ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> servicio.actual(ID, "ana@ejemplo.com", null))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> {
				assertThat(e.estado()).isEqualTo(403);
				assertThat(e.detalles()).containsExactly(Consentimientos.FALTA);
			});
		verify(usuarios, never()).insertar(any(), anyString(), anyString(), any());
	}

	@Test
	void sg12SumaLaFotoDeGoogleSiNoTenia() {
		when(usuarios.buscar(ID)).thenReturn(Optional.of(new Usuario(ID, "ana@ejemplo.com", "Ana", null)));

		Usuario u = servicio.actual(ID, "ana@ejemplo.com", Map.of("full_name", "Otra", "avatar_url", FOTO));

		assertThat(u).isEqualTo(new Usuario(ID, "ana@ejemplo.com", "Ana", FOTO));
		verify(usuarios).completarFoto(ID, FOTO);
	}

	@ParameterizedTest
	@ValueSource(strings = { "http://lh3.googleusercontent.com/a", "https://otro.com/a",
			"https://googleusercontent.com.otro.com/a", "javascript:alert(1)", "no es una dirección" })
	void ignoraUnaFotoQueNoEsDeGoogle(String foto) {
		when(usuarios.buscar(ID)).thenReturn(Optional.of(new Usuario(ID, "ana@ejemplo.com", "Ana", null)));

		assertThat(servicio.actual(ID, "ana@ejemplo.com", Map.of("avatar_url", foto)).foto()).isNull();
		verify(usuarios, never()).completarFoto(any(), any());
	}

	@Test
	void siElCorreoEsDeOtroUsuarioFalla() {
		when(usuarios.buscar(ID)).thenReturn(Optional.empty());

		assertThatIllegalStateException()
			.isThrownBy(() -> servicio.actual(ID, "ana@ejemplo.com", CONSENTIMIENTO));
	}

}
