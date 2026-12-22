package ar.com.scandalo.comun.archivos;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** Formatos admitidos (ID-1, CP-03). */
class TipoArchivoTest {

	private static byte[] bytes(String latin1) {
		return latin1.getBytes(StandardCharsets.ISO_8859_1);
	}

	@Test
	void id1ReconoceElFormatoPorElContenido() {
		assertThat(TipoArchivo.segun(bytes("\u00FF\u00D8\u00FF\u00E0..JFIF"))).contains(TipoArchivo.JPG);
		assertThat(TipoArchivo.segun(bytes("\u0089PNG\r\n\u001A\n...."))).contains(TipoArchivo.PNG);
		assertThat(TipoArchivo.segun(bytes("%PDF-1.7\n"))).contains(TipoArchivo.PDF);
		assertThat(TipoArchivo.segun(bytes("\u00EF\u00BB\u00BF%PDF-1.4"))).contains(TipoArchivo.PDF);
	}

	@Test
	void cp03LosDemasNoEntran() {
		// Un .docx es un ZIP; el HEIC del iPhone empieza con «ftypheic».
		for (String otro : new String[] { "PK\u0003\u0004word/document.xml", "\0\0\0\u0018ftypheic", "GIF89a",
				"<html>", "\u00FF\u00D8", "" }) {
			assertThat(TipoArchivo.segun(bytes(otro))).isEmpty();
		}
	}

}
