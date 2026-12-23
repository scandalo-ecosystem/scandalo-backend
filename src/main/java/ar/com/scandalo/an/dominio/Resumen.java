package ar.com.scandalo.an.dominio;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.web.util.HtmlUtils;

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
			html.append("<h2 style=\"font-size:16px;margin:24px 0 8px\">").append(seguro(negocio)).append("</h2><ul>");
			texto.append("\n").append(negocio).append("\n");
			titulos.stream().limit(POR_NEGOCIO).forEach(t -> {
				html.append("<li style=\"margin:6px 0\">").append(seguro(t)).append("</li>");
				texto.append("- ").append(t).append("\n");
			});
			html.append("</ul>");
			if (titulos.size() > POR_NEGOCIO) {
				String mas = "Y " + (titulos.size() - POR_NEGOCIO) + " más en Scandalo.";
				html.append("<p>").append(mas).append("</p>");
				texto.append(mas).append("\n");
			}
		});
		texto.append("\nVelas en ").append(web).append("/reportes\n\nPara no recibir este correo, desactivalo en ")
			.append(web)
			.append("/perfil\n");
		return new Resumen(asunto, PLANTILLA.formatted(seguro(nombre), asunto, html, seguro(web), seguro(web)),
				texto.toString());
	}

	private static String seguro(String texto) {
		return HtmlUtils.htmlEscape(texto, "UTF-8");
	}

	private static final String PLANTILLA = """
			<!DOCTYPE html>
			<html lang="es">
			<body style="margin:0;padding:24px;background:#f5f5f5;font-family:Arial,sans-serif;font-size:15px;color:#1c1917">
			<div style="max-width:560px;margin:0 auto;padding:24px;background:#ffffff;border-radius:12px">
			<p style="margin:0 0 8px">Hola, %s:</p>
			<h1 style="font-size:20px;margin:0">%s</h1>
			%s
			<p style="margin:28px 0"><a href="%s/reportes" style="padding:12px 20px;color:#ffffff;background:#003840;\
			border-radius:8px;text-decoration:none">Ver las alertas</a></p>
			<p style="font-size:13px;color:#57534e">Recibís este correo una vez por día si hay alertas críticas nuevas. \
			Podés desactivarlo en <a href="%s/perfil" style="color:#57534e">Mi perfil</a>.</p>
			</div>
			</body>
			</html>
			""";

}
