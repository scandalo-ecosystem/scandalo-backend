package ar.com.scandalo.sg.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.ReglaContrasena;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Registro con correo (CU-01 S-1, SG-1, SG-1.3). */
@ExtendWith(MockitoExtension.class)
class ServicioRegistroTest {

	private static final Instant AHORA = Instant.parse("2026-12-21T15:00:00Z");

	private static final UUID ID = UUID.fromString("6f1c2b0e-1d2a-4c55-9a77-0b6a9c1e2f30");

	@Mock
	private ClienteAuth clienteAuth;

	@Mock
	private RepositorioUsuarios usuarios;

	private ServicioRegistro servicio;

	@BeforeEach
	void preparar() {
		servicio = new ServicioRegistro(clienteAuth, usuarios, Clock.fixed(AHORA, ZoneOffset.UTC));
	}

	@Test
	void creaLaCuentaYGuardaElUsuarioConElConsentimiento() {
		when(usuarios.existeCorreo("ana@ejemplo.com")).thenReturn(false);
		when(clienteAuth.registrar("ana@ejemplo.com", "Cocina2026", "Ana Pérez", AHORA)).thenReturn(ID);

		servicio.registrar(" Ana@Ejemplo.com ", "Cocina2026", " Ana Pérez ", true);

		verify(usuarios).insertar(ID, "ana@ejemplo.com", "Ana Pérez", AHORA);
	}

	@Test
	void correoYaRegistradoNoLlamaASupabase() {
		when(usuarios.existeCorreo("ana@ejemplo.com")).thenReturn(true);

		assertThatThrownBy(() -> servicio.registrar("Ana@Ejemplo.com", "Cocina2026", "Ana", true))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> {
				assertThat(e.estado()).isEqualTo(409);
				assertThat(e.getMessage()).isEqualTo(ServicioRegistro.CORREO_REGISTRADO);
			});
		verify(clienteAuth, never()).registrar(anyString(), anyString(), anyString(), any());
	}

	@Test
	void supabaseInformaCorreoExistenteDevuelveElMismoMensaje() {
		when(usuarios.existeCorreo("ana@ejemplo.com")).thenReturn(false);
		when(clienteAuth.registrar(anyString(), anyString(), anyString(), any()))
			.thenThrow(new ErrorDeNegocio(409, ServicioRegistro.CORREO_REGISTRADO));

		assertThatThrownBy(() -> servicio.registrar("ana@ejemplo.com", "Cocina2026", "Ana", true))
			.hasMessage(ServicioRegistro.CORREO_REGISTRADO);
		verify(usuarios, never()).insertar(any(), anyString(), anyString(), any());
	}

	@Test
	void sinAceptarLosDocumentosLegalesNoCreaLaCuenta() {
		assertThatThrownBy(() -> servicio.registrar("ana@ejemplo.com", "Cocina2026", "Ana", false))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> {
				assertThat(e.estado()).isEqualTo(400);
				assertThat(e.getMessage()).isEqualTo(ServicioRegistro.FALTA_ACEPTACION);
			});
		verify(clienteAuth, never()).registrar(anyString(), anyString(), anyString(), any());
	}

	@Test
	void contrasenaInvalidaDevuelveLoQueFalta() {
		assertThatThrownBy(() -> servicio.registrar("ana@ejemplo.com", "CocinaRica", "Ana", true))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> {
				assertThat(e.estado()).isEqualTo(400);
				assertThat(e.detalles()).containsExactly(ReglaContrasena.FALTA_NUMERO);
			});
		verify(clienteAuth, never()).registrar(anyString(), anyString(), anyString(), any());
	}

	@Test
	void reintentoConElMismoIdNoDuplicaElUsuario() {
		when(usuarios.existeCorreo("ana@ejemplo.com")).thenReturn(false);
		when(clienteAuth.registrar(anyString(), anyString(), anyString(), any())).thenReturn(ID);

		servicio.registrar("ana@ejemplo.com", "Cocina2026", "Ana", true);
		servicio.registrar("ana@ejemplo.com", "Cocina2026", "Ana", true);

		verify(usuarios, org.mockito.Mockito.times(2)).insertar(eq(ID), eq("ana@ejemplo.com"), eq("Ana"), any());
	}

}
