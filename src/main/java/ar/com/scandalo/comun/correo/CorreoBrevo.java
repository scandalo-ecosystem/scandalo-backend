package ar.com.scandalo.comun.correo;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Brevo por su API web: Render tiene cerrados los puertos de SMTP en el plan gratuito (AN-3). */
@Component
public class CorreoBrevo implements CanalCorreo {

	static final String URL = "https://api.brevo.com/v3/smtp/email";

	private static final String NOMBRE = "Scandalo";

	private final RestClient http;

	private final String clave;

	private final String remitente;

	public CorreoBrevo(RestClient.Builder builder, @Value("${scandalo.correo.clave}") String clave,
			@Value("${scandalo.correo.remitente}") String remitente) {
		this.http = builder.build();
		this.clave = clave.strip();
		this.remitente = remitente.strip();
	}

	@Override
	public boolean configurado() {
		return !clave.isEmpty() && !remitente.isEmpty();
	}

	@Override
	public void enviar(Correo c) {
		Map<String, Object> cuerpo = new HashMap<>(Map.of("sender", Map.of("name", NOMBRE, "email", remitente), "to",
				List.of(Map.of("name", c.nombre(), "email", c.direccion())), "subject", c.asunto(), "htmlContent",
				c.html(), "textContent", c.texto(), "headers", Map.of("IdempotencyKey", c.clave())));
		if (c.responderA() != null) {
			cuerpo.put("replyTo", Map.of("email", c.responderA()));
		}
		try {
			http.post()
				.uri(URL)
				.header("api-key", clave)
				.contentType(MediaType.APPLICATION_JSON)
				.body(cuerpo)
				.retrieve()
				.toBodilessEntity();
		}
		catch (RestClientResponseException e) {
			if (e.getResponseBodyAsString().contains("duplicate_parameter")) {
				// Ya había aceptado uno con esta clave: el correo salió, aunque no nos hayamos enterado.
				return;
			}
			// Sin el detalle, que puede traer la dirección. Un 400 es de este correo; lo demás les pasa a todos.
			throw new CorreoNoEnviado("Brevo respondió " + e.getStatusCode().value(), e.getStatusCode().value() != 400);
		}
		catch (RestClientException e) {
			throw new CorreoNoEnviado("Brevo no contestó", true);
		}
	}

}
