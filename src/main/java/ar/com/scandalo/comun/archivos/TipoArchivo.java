package ar.com.scandalo.comun.archivos;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.springframework.core.io.Resource;

/** Formatos que se aceptan (ID-1, PC-1). Se reconocen por el contenido: el nombre y el navegador pueden mentir. */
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

	/** Vacío si no se reconoce o pasa los 10 MB. */
	public static Optional<TipoArchivo> de(Resource archivo) throws IOException {
		if (archivo.contentLength() > TAMANO_MAXIMO) {
			return Optional.empty();
		}
		try (InputStream datos = archivo.getInputStream()) {
			return segun(datos.readNBytes(INICIO));
		}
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
