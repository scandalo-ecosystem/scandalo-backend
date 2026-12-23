package ar.com.scandalo.sg.dominio;

import static ar.com.scandalo.comun.correo.PlantillaCorreo.seguro;

import ar.com.scandalo.comun.correo.PlantillaCorreo;
import ar.com.scandalo.comun.dominio.Rol;

/** Texto del correo de invitación (CU-05). */
public record CorreoInvitacion(String asunto, String html, String texto) {

	private static final String CONTENIDO = """
			<p style="margin:16px 0 0;font-size:16px;line-height:24px"><strong>%s</strong> te invitó a trabajar en \
			<strong>%s</strong> como <strong>%s</strong>.</p>
			<p style="margin:12px 0 0;font-size:15px;line-height:22px;color:#5f5a5f">%s</p>
			""";

	private static final String AVISO = "Entrá con este mismo correo, o creá tu cuenta con él. El enlace vence en 7 días.";

	private static final String PIE = "Si no conocés a esta persona, ignorá este correo.";

	public static CorreoInvitacion de(String invita, String negocio, Rol rol, String web, String token) {
		String enlace = web + "/invitacion#" + token;
		String asunto = "Te invitaron a " + negocio + " en Scandalo";
		return new CorreoInvitacion(asunto,
				PlantillaCorreo.html(web, "Hola:", asunto,
						CONTENIDO.formatted(seguro(invita), seguro(negocio), rol.nombre(), AVISO), "Ver la invitación",
						enlace, PIE),
				"Hola:\n\n" + invita + " te invitó a trabajar en " + negocio + " como " + rol.nombre() + ".\n\n"
						+ "Ver la invitación: " + enlace + "\n\n" + AVISO + "\n\n" + PIE + "\n");
	}

}
