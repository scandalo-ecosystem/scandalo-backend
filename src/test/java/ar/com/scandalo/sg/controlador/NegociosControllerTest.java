package ar.com.scandalo.sg.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.comun.seguridad.Controles;
import ar.com.scandalo.comun.seguridad.RepositorioControles;
import ar.com.scandalo.comun.seguridad.SeguridadConfig;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NegocioDelUsuario;
import ar.com.scandalo.sg.servicio.ServicioNegocios;
import ar.com.scandalo.sg.servicio.ServicioNegocios.DatosNegocio;
import ar.com.scandalo.sg.servicio.ServicioUsuarios;

/** API de negocios y negocio activo (CU-04, SG-2, CP-12.1, CP-12.2). */
@WebMvcTest(NegociosController.class)
@Import(SeguridadConfig.class)
class NegociosControllerTest {

	private static final UUID USUARIO = UUID.fromString("6f1c2b0e-1d2a-4c55-9a77-0b6a9c1e2f30");

	private static final UUID NEGOCIO = UUID.fromString("0b6a9c1e-2f30-4c55-9a77-6f1c2b0e1d2a");

	private static final NegocioDelUsuario DONATO = new NegocioDelUsuario(NEGOCIO, "Donato Resto", Rubro.RESTAURANTE,
			"30-71234567-1", Moneda.ARS, Plan.AVANZADO, Rol.DUENO);

	@Autowired
	private MockMvcTester mvc;

	@MockitoBean
	private ServicioNegocios negocios;

	@MockitoBean
	private ServicioUsuarios usuarios;

	@MockitoBean
	private RepositorioControles controles;

	@BeforeEach
	void sinNegocioActivo() {
		elNegocioActivoEs(null);
	}

	private void elNegocioActivoEs(NegocioActivo negocio) {
		when(controles.leer(any(), any(), any())).thenReturn(new Controles(true, false, true, negocio));
	}

	private static org.springframework.test.web.servlet.request.RequestPostProcessor usuario() {
		return jwt().jwt(j -> j.subject(USUARIO.toString()).claim("email", "ana@ejemplo.com"));
	}

	@Test
	void sg2CreaElNegocio() {
		when(negocios.crear(eq(USUARIO), any())).thenReturn(DONATO);

		assertThat(mvc.post()
			.uri("/negocios")
			.with(usuario())
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
					{"nombre": "Donato Resto", "rubro": "RESTAURANTE", "cuit": "30-71234567-1", "moneda": "ARS", "plan": "AVANZADO"}"""))
			.hasStatus(201)
			.bodyJson()
			.isLenientlyEqualTo("""
					{"nombre": "Donato Resto", "rol": "DUENO", "plan": "AVANZADO", "rubro": "RESTAURANTE"}""");
		verify(negocios).crear(USUARIO,
				new DatosNegocio("Donato Resto", "RESTAURANTE", "30-71234567-1", "ARS", "AVANZADO"));
		verify(usuarios).actual(eq(USUARIO), eq("ana@ejemplo.com"), any());
	}

	@Test
	void cuitInvalidoDevuelve400ConElMensaje() {
		when(negocios.crear(eq(USUARIO), any()))
			.thenThrow(new ErrorDeNegocio(400, ServicioNegocios.CUIT_INVALIDO, List.of("cuit")));

		assertThat(mvc.post().uri("/negocios").with(usuario()).contentType(MediaType.APPLICATION_JSON).content("{}"))
			.hasStatus(400)
			.bodyJson()
			.isLenientlyEqualTo("""
					{"mensaje": "El CUIT no es válido. Revisá los 11 números.", "detalles": ["cuit"]}""");
	}

	@Test
	void sinTokenEs401() {
		assertThat(mvc.get().uri("/me/negocios")).hasStatus(401);
	}

	@Test
	void listaLosNegociosDelUsuario() {
		when(negocios.delUsuario(USUARIO)).thenReturn(List.of(DONATO));

		assertThat(mvc.get().uri("/me/negocios").with(usuario())).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				[{"id": "0b6a9c1e-2f30-4c55-9a77-6f1c2b0e1d2a", "nombre": "Donato Resto", "rol": "DUENO"}]""");
	}

	@Test
	void cp121NegocioAjenoEs404() {
		when(negocios.buscar(USUARIO, NEGOCIO)).thenThrow(new ErrorDeNegocio(404, "No existe."));

		assertThat(mvc.get().uri("/negocios/" + NEGOCIO).with(usuario())).hasStatus(404);
	}

	@Test
	void cp122NegocioActivoAjenoEs403() {
		assertThat(mvc.get().uri("/negocio").with(usuario()).header(NegocioActivo.CABECERA, NEGOCIO.toString()))
			.hasStatus(403)
			.bodyJson()
			.isLenientlyEqualTo("""
					{"mensaje": "No tenés acceso a este negocio."}""");
	}

	@Test
	void sinNegocioActivoEs400() {
		assertThat(mvc.get().uri("/negocio").with(usuario())).hasStatus(400);
		assertThat(mvc.get().uri("/negocio").with(usuario()).header(NegocioActivo.CABECERA, "no-es-uuid"))
			.hasStatus(400);
	}

	@Test
	void negocioActivoPropio() {
		elNegocioActivoEs(new NegocioActivo(NEGOCIO, USUARIO, Rol.DUENO, Plan.AVANZADO));
		when(negocios.buscar(USUARIO, NEGOCIO)).thenReturn(DONATO);

		assertThat(mvc.get().uri("/negocio").with(usuario()).header(NegocioActivo.CABECERA, NEGOCIO.toString()))
			.hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("""
					{"nombre": "Donato Resto"}""");
	}

}
