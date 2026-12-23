package ar.com.scandalo.an.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import ar.com.scandalo.an.dominio.Resumen.Renglon;

/** Texto del resumen diario (AN-3). */
class ResumenTest {

	private static final String WEB = "https://web.ejemplo";

	@Test
	void agrupaPorNegocio() {
		Resumen r = Resumen.de("Ana", List.of(new Renglon("Bar", "Queso aumentó 20,0%"),
				new Renglon("Bar", "Sal aumentó 30,0%"), new Renglon("Resto", "Pizza quedó con margen de 40,0%")), WEB);
		assertThat(r.asunto()).isEqualTo("Tenés 3 alertas críticas nuevas");
		assertThat(r.texto()).isEqualTo("""
				Hola, Ana:

				Tenés 3 alertas críticas nuevas.

				Bar
				- Queso aumentó 20,0%
				- Sal aumentó 30,0%

				Resto
				- Pizza quedó con margen de 40,0%

				Velas en https://web.ejemplo/reportes

				Para no recibir este correo, desactivalo en https://web.ejemplo/perfil
				""");
		assertThat(r.html()).contains("Hola, Ana:", "Queso aumentó 20,0%", "href=\"https://web.ejemplo/reportes\"",
				"href=\"https://web.ejemplo/perfil\"", "src=\"https://web.ejemplo/logo-scandalo.png\"");
	}

	@Test
	void loQueEscribioElUsuarioNoEsHtml() {
		Resumen r = Resumen.de("<b>Ana</b>", List.of(new Renglon("Bar & <i>", "<script>x</script> 100%")), WEB);
		assertThat(r.asunto()).isEqualTo("Tenés 1 alerta crítica nueva");
		assertThat(r.html()).doesNotContain("<script>", "<b>Ana", "<i>").contains("Bar &amp; &lt;i&gt;");
	}

	@Test
	void muchasSeCortan() {
		List<Renglon> doce = IntStream.range(0, 12).mapToObj(i -> new Renglon("Bar", "Alerta " + i)).toList();
		Resumen r = Resumen.de("Ana", doce, WEB);
		assertThat(r.texto()).contains("Alerta 9", "Y 2 más en Scandalo.").doesNotContain("Alerta 10");
		assertThat(r.html()).contains("Y 2 más en Scandalo.");
	}

}
