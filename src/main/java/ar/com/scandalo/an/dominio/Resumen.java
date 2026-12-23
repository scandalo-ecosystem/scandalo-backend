package ar.com.scandalo.an.dominio;

import static ar.com.scandalo.comun.correo.PlantillaCorreo.seguro;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import ar.com.scandalo.comun.correo.PlantillaCorreo;

/** Texto del resumen diario. No lleva precios: solo el negocio y el título de cada alerta (AN-3). */
public record Resumen(String asunto, String html, String texto) {

	/** Título de una alerta crítica y nombre de su negocio. */
	public record Renglon(String negocio, String titulo) {
	}

	private static final int POR_NEGOCIO = 10;

	/** Los renglones vienen ordenados; {@code web} es la dirección de la aplicación. */
	public static Resumen de(String nombre, List<Renglon> renglones, String web) {
		int n = renglones.size();
		String asunto = n == 1 ? "Tenés 1 alerta crítica nueva" : "Tenés " + n + " alertas críticas nuevas";
		Map<String, List<String>> negocios = new LinkedHashMap<>();
		renglones.forEach(r -> negocios.computeIfAbsent(r.negocio(), k -> new ArrayList<>()).add(r.titulo()));

		StringBuilder html = new StringBuilder();
		StringBuilder texto = new StringBuilder("Hola, " + nombre + ":\n\n" + asunto + ".\n");
		negocios.forEach((negocio, titulos) -> {
			html.append(NEGOCIO.formatted(seguro(negocio)));
			texto.append("\n").append(negocio).append("\n");
			titulos.stream().limit(POR_NEGOCIO).forEach(t -> {
				html.append(ALERTA.formatted(seguro(t)));
				texto.append("- ").append(t).append("\n");
			});
			if (titulos.size() > POR_NEGOCIO) {
				String mas = "Y " + (titulos.size() - POR_NEGOCIO) + " más en Scandalo.";
				html.append("<p style=\"margin:12px 0 0;font-size:14px;color:#5f5a5f\">").append(mas).append("</p>");
				texto.append(mas).append("\n");
			}
		});
		texto.append("\nVelas en ").append(web).append("/reportes\n\nPara no recibir este correo, desactivalo en ")
			.append(web)
			.append("/perfil\n");
		return new Resumen(asunto, PlantillaCorreo.html(web, "Hola, " + nombre + ":", asunto, html.toString(),
				"Ver las alertas", web + "/reportes", PIE.formatted(seguro(web))), texto.toString());
	}

	private static final String NEGOCIO = """
			<h2 style="margin:28px 0 10px;font-size:13px;letter-spacing:0.6px;text-transform:uppercase;color:#023341">%s</h2>
			""";

	private static final String ALERTA = """
			<table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="margin:0 0 8px"><tr>
			<td style="padding:14px 16px;background:#fdecea;border-left:4px solid #c62828;border-radius:8px;\
			font-size:16px;line-height:22px;font-weight:bold;color:#1d161d">%s</td>
			</tr></table>
			""";

	private static final String PIE = """
			Recibís este correo una vez por día si hay alertas críticas nuevas.<br>
			Podés desactivarlo en <a href="%s/perfil" style="color:#b84300">Mi perfil</a>.""";

}
