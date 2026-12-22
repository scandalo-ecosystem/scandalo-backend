package ar.com.scandalo.sg.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.ReglaContrasena;
import ar.com.scandalo.sg.servicio.ServicioRegistro;

/** POST /auth/registrar (CU-01 S-1, SG-1, SG-1.3, E-2, E-4). */
@WebMvcTest(RegistroController.class)
@org.springframework.context.annotation.Import(ar.com.scandalo.comun.seguridad.SeguridadConfig.class)
class RegistroControllerTest {

	private static final String VALIDA = """
			{"nombre": "Ana Pérez", "email": "Ana@Ejemplo.com", "contrasena": "Cocina2026", "aceptaDocumentos": true}""";

	@Autowired
	private MockMvcTester mvc;

	@MockitoBean
	private ServicioRegistro servicio;

	private MockMvcTester.MockMvcRequestBuilder post(String cuerpo) {
		return mvc.post().uri("/auth/registrar").contentType(MediaType.APPLICATION_JSON).content(cuerpo);
	}

	@Test
	void cuentaCreadaDevuelve201ConElCorreo() {
		assertThat(post(VALIDA)).hasStatus(201).bodyJson().isLenientlyEqualTo("""
				{"email": "ana@ejemplo.com"}""");
		verify(servicio).registrar("Ana@Ejemplo.com", "Cocina2026", "Ana Pérez", true);
	}

	@Test
	void correoRepetidoDevuelve409ConElMensajeDeSg13() {
		doThrow(new ErrorDeNegocio(409, ServicioRegistro.CORREO_REGISTRADO)).when(servicio)
			.registrar(anyString(), anyString(), anyString(), anyBoolean());

		assertThat(post(VALIDA)).hasStatus(409).bodyJson().isLenientlyEqualTo("""
				{"mensaje": "Ya existe una cuenta con ese correo. Iniciá sesión o recuperá tu contraseña."}""");
	}

	@Test
	void contrasenaInvalidaDevuelve400ConLoQueFalta() {
		doThrow(new ErrorDeNegocio(400, ServicioRegistro.CONTRASENA_INVALIDA,
				List.of(ReglaContrasena.FALTA_NUMERO)))
			.when(servicio)
			.registrar(anyString(), anyString(), anyString(), anyBoolean());

		assertThat(post(VALIDA)).hasStatus(400).bodyJson().isLenientlyEqualTo("""
				{"detalles": ["Falta al menos un número."]}""");
	}

	@Test
	void sinAceptacionDevuelve400() {
		doThrow(new ErrorDeNegocio(400, ServicioRegistro.FALTA_ACEPTACION)).when(servicio)
			.registrar(anyString(), anyString(), anyString(), anyBoolean());

		assertThat(post(VALIDA.replace("true", "false"))).hasStatus(400);
	}

	@Test
	void datosIncompletosDevuelven400SinLlamarAlServicio() {
		assertThat(post("""
				{"nombre": "", "email": "no-es-correo", "contrasena": "Cocina2026"}""")).hasStatus(400)
			.bodyJson()
			.isLenientlyEqualTo("""
					{"mensaje": "Revisá los datos ingresados.", "detalles": ["email", "nombre"]}""");
		assertThat(post("no es json")).hasStatus(400);
		verify(servicio, never()).registrar(anyString(), anyString(), anyString(), anyBoolean());
	}

	@Test
	void serviciosCaidosDevuelven503() {
		doThrow(new ErrorDeNegocio(503, "No pudimos crear la cuenta. Intentá nuevamente en unos minutos."))
			.when(servicio)
			.registrar(anyString(), anyString(), anyString(), anyBoolean());

		assertThat(post(VALIDA)).hasStatus(503);
	}

}
