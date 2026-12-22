package ar.com.scandalo.sg.repositorio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ar.com.scandalo.comun.error.ErrorDeNegocio;

/** Borrado de la cuenta en Supabase Auth (SG-7). */
class AdministradorCuentasSupabaseTest {

	private static final UUID ID = UUID.randomUUID();

	private final RestClient.Builder builder = RestClient.builder();

	private final MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();

	private AdministradorCuentasSupabase conClave(String clave) {
		return new AdministradorCuentasSupabase(builder, "https://proyecto.supabase.co/", clave);
	}

	private void falla(AdministradorCuentasSupabase a) {
		assertThatThrownBy(() -> a.eliminar(ID)).isInstanceOfSatisfying(ErrorDeNegocio.class,
				e -> assertThat(e.estado()).isEqualTo(503));
	}

	@Test
	void sg7BorraConLaClaveSecreta() {
		servidor.expect(requestTo("https://proyecto.supabase.co/auth/v1/admin/users/" + ID))
			.andExpect(method(HttpMethod.DELETE))
			.andExpect(header("apikey", "de-prueba"))
			.andExpect(header("Authorization", "Bearer de-prueba"))
			.andRespond(withSuccess());

		conClave(" de-prueba ").eliminar(ID);
		servidor.verify();
	}

	@Test
	void siLaCuentaYaNoExisteLaDaPorBorrada() {
		servidor.expect(method(HttpMethod.DELETE)).andRespond(withStatus(HttpStatus.NOT_FOUND));

		conClave("de-prueba").eliminar(ID);
		servidor.verify();
	}

	@Test
	void claveRechazadaOSinConexionEs503() {
		servidor.expect(method(HttpMethod.DELETE)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
		falla(conClave("mala"));
		servidor.reset();
		servidor.expect(method(HttpMethod.DELETE)).andRespond(withException(new IOException("sin red")));
		falla(conClave("de-prueba"));
	}

	@Test
	void sinClaveCargadaNoLlamaASupabase() {
		falla(conClave(""));
		servidor.verify();
	}

}
