package ar.com.scandalo.sg.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioDesarrolladores;
import ar.com.scandalo.sg.repositorio.RepositorioDesarrolladores.Evento;

class ServicioDesarrolladoresTest {

	private static final Instant AHORA = Instant.parse("2026-12-22T12:00:00Z");

	private final RepositorioDesarrolladores repositorio = mock(RepositorioDesarrolladores.class);

	private ServicioDesarrolladores servicio(boolean activo) {
		return new ServicioDesarrolladores(repositorio, Clock.fixed(AHORA, ZoneOffset.UTC), activo);
	}

	@Test
	void apagadoNoControlaNiAnotaNada() {
		ServicioDesarrolladores s = servicio(false);
		s.pasar("x@ejemplo.com", "n");
		s.controlarCorreo("x@ejemplo.com", "n");
		s.controlarSesion("x@ejemplo.com", false, UUID.randomUUID(), "n");
		assertThat(s.activo()).isFalse();
		verifyNoInteractions(repositorio);
	}

	@Test
	void recortaElNavegadorALoQueEntraEnLaTabla() {
		assertThatThrownBy(() -> servicio(true).controlarCorreo(" X@Ejemplo.com ", "n".repeat(500)))
			.isInstanceOf(ErrorDeNegocio.class);
		verify(repositorio).anotar(eq("x@ejemplo.com"), eq(Evento.RECHAZADO), eq("n".repeat(300)), isNull(), any());
	}

	@Test
	void unTokenSinCorreoSeRechaza() {
		assertThatThrownBy(() -> servicio(true).controlarSesion(null, false, null, null)).isInstanceOf(ErrorDeNegocio.class);
	}

}
