package ar.com.scandalo.comun.archivos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ar.com.scandalo.comun.archivos.AlmacenArchivos.Bucket;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.NoDisponible;

/** Pedidos a Supabase Storage (ID-1, ID-5, PC-1). */
class AlmacenSupabaseTest {

	private static final String BASE = "https://proyecto.supabase.co/storage/v1/object/";

	private final RestClient.Builder builder = RestClient.builder();

	private final MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();

	private AlmacenSupabase conClave(String clave) {
		return new AlmacenSupabase(builder, "https://proyecto.supabase.co/", clave);
	}

	@Test
	void id1GuardaConLaClaveSecretaYElTipoReal() {
		byte[] pdf = "%PDF-1.7".getBytes();
		servidor.expect(requestTo(BASE + "comprobantes/n/a.pdf"))
			.andExpect(method(HttpMethod.POST))
			.andExpect(header("apikey", "de-prueba"))
			.andExpect(header("Authorization", "Bearer de-prueba"))
			.andExpect(header("Content-Type", "application/pdf"))
			.andExpect(content().bytes(pdf))
			.andRespond(withSuccess());

		conClave(" de-prueba ").guardar(Bucket.COMPROBANTES, "n/a.pdf", new ByteArrayResource(pdf), TipoArchivo.PDF);
		servidor.verify();
	}

	@Test
	void borraVariosJuntos() {
		servidor.expect(requestTo(BASE + "comprobantes"))
			.andExpect(method(HttpMethod.DELETE))
			.andExpect(content().json("{\"prefixes\": [\"n/a.pdf\", \"n/b.jpg\"]}"))
			.andRespond(withSuccess());

		conClave("de-prueba").borrar(Bucket.COMPROBANTES, List.of("n/a.pdf", "n/b.jpg"));
		servidor.verify();
	}

	@Test
	void id5ElEnlaceVenceALos60Segundos() {
		servidor.expect(requestTo(BASE + "sign/comprobantes/n/a.pdf"))
			.andExpect(content().json("{\"expiresIn\": 60}"))
			.andRespond(withSuccess("{\"signedURL\": \"/object/sign/comprobantes/n/a.pdf?token=t\"}",
					MediaType.APPLICATION_JSON));

		assertThat(conClave("de-prueba").enlace(Bucket.COMPROBANTES, "n/a.pdf")).isEqualTo(BASE + "sign/comprobantes/n/a.pdf?token=t");
	}

	@Test
	void pc1FirmaVariasFotosJuntasYSalteaLasQueNoExisten() {
		servidor.expect(requestTo(BASE + "sign/platos"))
			.andExpect(content().json("{\"expiresIn\": 3600, \"paths\": [\"n/a.jpg\", \"n/b.jpg\"]}"))
			.andRespond(withSuccess("""
					[{"error": null, "path": "n/a.jpg", "signedURL": "/object/sign/platos/n/a.jpg?token=t"},
					 {"error": "Either the object does not exist", "path": "n/b.jpg", "signedURL": null}]""",
					MediaType.APPLICATION_JSON));

		assertThat(conClave("de-prueba").enlaces(Bucket.PLATOS, List.of("n/a.jpg", "n/b.jpg")))
			.containsExactly(entry("n/a.jpg", BASE + "sign/platos/n/a.jpg?token=t"));
		assertThat(conClave("de-prueba").enlaces(Bucket.PLATOS, List.of())).isEmpty();
	}

	@Test
	void sinClaveSinConexionORechazadoAvisa() {
		assertThatThrownBy(() -> conClave(" ").enlace(Bucket.COMPROBANTES, "n/a.pdf")).isInstanceOf(NoDisponible.class);

		servidor.expect(method(HttpMethod.POST)).andRespond(withStatus(HttpStatus.FORBIDDEN));
		assertThatThrownBy(() -> conClave("mala").enlace(Bucket.COMPROBANTES, "n/a.pdf")).isInstanceOf(NoDisponible.class);
		servidor.reset();
		servidor.expect(method(HttpMethod.DELETE)).andRespond(withException(new IOException("sin red")));
		assertThatThrownBy(() -> conClave("de-prueba").borrar(Bucket.COMPROBANTES, List.of("n/a.pdf"))).isInstanceOf(NoDisponible.class);
		servidor.reset();
		servidor.expect(method(HttpMethod.POST)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
		assertThatThrownBy(() -> conClave("de-prueba").enlace(Bucket.COMPROBANTES, "n/a.pdf")).isInstanceOf(NoDisponible.class);
	}

}
