package ar.com.scandalo.sg.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios.Usuario;

/** GET /me: usuario autenticado y fila faltante (diseño de ingreso-con-correo, decisión 5). */
@ExtendWith(MockitoExtension.class)
class ServicioUsuariosTest {

	private static final UUID ID = UUID.randomUUID();

	private static final Instant AHORA = Instant.parse("2026-12-21T21:20:00Z");

	@Mock
	private RepositorioUsuarios usuarios;

	private ServicioUsuarios servicio;

	@BeforeEach
	void preparar() {
		servicio = new ServicioUsuarios(usuarios, Clock.fixed(AHORA, ZoneOffset.UTC));
	}

	@Test
	void devuelveElUsuarioGuardado() {
		Usuario ana = new Usuario(ID, "ana@ejemplo.com", "Ana");
		when(usuarios.buscar(ID)).thenReturn(Optional.of(ana));

		assertThat(servicio.actual(ID, "ana@ejemplo.com", Map.of())).isEqualTo(ana);
		verify(usuarios, never()).insertar(any(), anyString(), anyString(), any());
	}

	@Test
	void creaLaFilaFaltanteConLosMetadatosDelRegistro() {
		when(usuarios.buscar(ID)).thenReturn(Optional.empty())
			.thenReturn(Optional.of(new Usuario(ID, "ana@ejemplo.com", "Ana Pérez")));

		Usuario u = servicio.actual(ID, "Ana@Ejemplo.com",
				Map.of("nombre", "Ana Pérez", "consentimiento_at", "2026-12-21T15:00:00Z"));

		assertThat(u).isEqualTo(new Usuario(ID, "ana@ejemplo.com", "Ana Pérez"));
		verify(usuarios).insertar(ID, "ana@ejemplo.com", "Ana Pérez", Instant.parse("2026-12-21T15:00:00Z"));
	}

	@Test
	void sinMetadatosUsaLaParteDelCorreo() {
		when(usuarios.buscar(ID)).thenReturn(Optional.empty())
			.thenReturn(Optional.of(new Usuario(ID, "ana@ejemplo.com", "ana")));

		assertThat(servicio.actual(ID, "ana@ejemplo.com", null).nombre()).isEqualTo("ana");
		verify(usuarios).insertar(ID, "ana@ejemplo.com", "ana", AHORA);
	}

	@Test
	void siElCorreoEsDeOtroUsuarioFalla() {
		when(usuarios.buscar(ID)).thenReturn(Optional.empty());

		org.assertj.core.api.Assertions.assertThatIllegalStateException()
			.isThrownBy(() -> servicio.actual(ID, "ana@ejemplo.com", null));
	}

}
