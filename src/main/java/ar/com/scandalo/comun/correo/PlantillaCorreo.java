package ar.com.scandalo.comun.correo;

import org.springframework.web.util.HtmlUtils;

/** Diseño común de los correos. Tablas y estilos en línea: los programas de correo ignoran las hojas de estilo. */
public final class PlantillaCorreo {

	private PlantillaCorreo() {
	}

	/**
	 * {@code contenido} y {@code pie} ya son HTML; lo demás se escapa acá.
	 * @param web dirección de la aplicación, sin barra final
	 */
	public static String html(String web, String saludo, String titulo, String contenido, String boton, String enlace,
			String pie) {
		return html(web, saludo, titulo, contenido + BOTON.formatted(seguro(enlace), seguro(boton)), pie);
	}

	/** Sin botón, para quien no tiene cuenta en Scandalo. */
	public static String html(String web, String saludo, String titulo, String contenido, String pie) {
		return HTML.formatted(seguro(titulo), seguro(web), seguro(saludo), seguro(titulo), contenido, pie);
	}

	public static String seguro(String texto) {
		return HtmlUtils.htmlEscape(texto, "UTF-8");
	}

	private static final String BOTON = """

			<table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="margin:28px 0 0"><tr>
			<td align="center" style="background:#c74a00;border-radius:10px">
			<a href="%s" style="display:block;padding:15px 20px;font-size:16px;font-weight:bold;\
			color:#ffffff;text-decoration:none">%s</a></td>
			</tr></table>""";

	private static final String HTML = """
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
			<p style="margin:0 0 6px;font-size:15px;color:#5f5a5f">%s</p>
			<h1 style="margin:0;font-size:24px;line-height:30px;color:#023341">%s</h1>
			%s
			</td></tr>
			<tr><td align="center" style="padding:18px 28px;background:#faf9f8;border-top:1px solid #ebe7e4;\
			font-size:13px;line-height:19px;color:#5f5a5f">
			%s</td></tr>
			</table>
			</td></tr></table>
			</body>
			</html>
			""";

}
