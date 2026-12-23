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
		String direccion = seguro(web);
		return new Resumen(asunto,
				PLANTILLA.formatted(asunto, direccion, seguro(nombre), asunto, html, direccion, direccion),
				texto.toString());
	}

	private static String seguro(String texto) {
		return HtmlUtils.htmlEscape(texto, "UTF-8");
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

	/** Tablas y estilos en línea: los programas de correo ignoran las hojas de estilo. */
	private static final String PLANTILLA = """
			<!DOCTYPE html>
			<html lang="es">
			<head>
			<meta charset="utf-8">
			<meta name="viewport" content="width=device-width, initial-scale=1">
			<title>%s</title>
			</head>
			<body style="margin:0;padding:0;background:#f1efed">
			<table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="background:#f1efed"><tr>
			<td align="center" style="padding:24px 12px;font-family:'Segoe UI',Roboto,Arial,sans-serif;color:#1d161d">
			<table role="presentation" width="100%%" cellpadding="0" cellspacing="0" \
			style="max-width:560px;background:#ffffff;border-radius:14px;overflow:hidden">
			<tr><td align="center" style="padding:22px 24px 18px;border-bottom:4px solid #fc6e20">
			<img src="%s/logo-scandalo.png" alt="Scandalo" height="96" \
			style="height:96px;width:auto;border:0;font-size:24px;font-weight:bold;color:#023341"></td></tr>
			<tr><td style="padding:28px 28px 32px">
			<p style="margin:0 0 6px;font-size:15px;color:#5f5a5f">Hola, %s:</p>
			<h1 style="margin:0;font-size:24px;line-height:30px;color:#023341">%s</h1>
			%s
			<table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="margin:28px 0 0"><tr>
			<td align="center" style="background:#c74a00;border-radius:10px">
			<a href="%s/reportes" style="display:block;padding:15px 20px;font-size:16px;font-weight:bold;\
			color:#ffffff;text-decoration:none">Ver las alertas</a></td>
			</tr></table>
			</td></tr>
			<tr><td align="center" style="padding:18px 28px;background:#faf9f8;border-top:1px solid #ebe7e4;\
			font-size:13px;line-height:19px;color:#5f5a5f">
			Recibís este correo una vez por día si hay alertas críticas nuevas.<br>
			Podés desactivarlo en <a href="%s/perfil" style="color:#b84300">Mi perfil</a>.</td></tr>
			</table>
			</td></tr></table>
			</body>
			</html>
			""";

}
