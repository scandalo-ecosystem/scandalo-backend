package ar.com.scandalo.id.repositorio;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import ar.com.scandalo.id.servicio.LectorOcr;

/**
 * En Render gratuito el servicio OCR se duerme y una solicitud lo despierta (Arquitectura 4.2). Sin la
 * dirección configurada no hace nada: el servicio corre siempre y mira la cola solo.
 */
@Component
public class LectorOcrWeb implements LectorOcr {

	private static final Logger log = LoggerFactory.getLogger(LectorOcrWeb.class);

	private final RestClient http;

	private final String url;

	public LectorOcrWeb(RestClient.Builder builder, @Value("${scandalo.ocr.url}") String url) {
		this.http = builder.build();
		this.url = url.strip().replaceAll("/+$", "");
	}

	@Override
	public void despertar() {
		if (!url.isEmpty()) {
			Thread.ofVirtual().name("despertar-ocr").start(this::llamar);
		}
	}

	void llamar() {
		try {
			http.get().uri(url + "/estado").retrieve().toBodilessEntity();
		}
		catch (RestClientException e) {
			log.warn("El servicio OCR no contestó: {}", e.getMessage());
		}
	}

}
