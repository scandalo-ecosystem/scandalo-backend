package ar.com.scandalo.id.dominio;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/** Formatos que se aceptan (ID-1). Se reconocen por el contenido: el nombre y el navegador pueden mentir. */
public enum TipoArchivo {

	JPG("jpg", "image/jpeg"), PNG("png", "image/png"), PDF("pdf", "application/pdf");

	/** Bytes del comienzo que hacen falta para reconocerlo. */
	public static final int INICIO = 1024;

	public static final long TAMANO_MAXIMO = 10L * 1024 * 1024;

	private final String extension;

	private final String mime;

	TipoArchivo(String extension, String mime) {
		this.extension = extension;
		this.mime = mime;
	}

	public String extension() {
		return extension;
	}

	public String mime() {
		return mime;
	}

	public static Optional<TipoArchivo> segun(byte[] inicio) {
		String texto = new String(inicio, StandardCharsets.ISO_8859_1);
		if (texto.startsWith("\u00FF\u00D8\u00FF")) {
			return Optional.of(JPG);
		}
		if (texto.startsWith("\u0089PNG\r\n\u001A\n")) {
			return Optional.of(PNG);
		}
		// Algunos programas escriben unos bytes antes de la marca del PDF.
		return texto.contains("%PDF-") ? Optional.of(PDF) : Optional.empty();
	}

}
