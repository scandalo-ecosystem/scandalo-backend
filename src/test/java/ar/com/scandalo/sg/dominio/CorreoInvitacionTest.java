package ar.com.scandalo.sg.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import ar.com.scandalo.comun.dominio.Rol;

/** Correo y clave de la invitación (CU-05, SG-6). */
class CorreoInvitacionTest {

	private static final String WEB = "https://web.ejemplo";

	@Test
	void diceQuienInvitaADondeYConQueRol() {
		CorreoInvitacion c = CorreoInvitacion.de("Donato", "Donato Resto", Rol.COCINERO, WEB, new TokenInvitacion("abc"));
		assertThat(c.asunto()).isEqualTo("Te invitaron a Donato Resto en Scandalo");
		assertThat(c.texto()).contains("Donato te invitó a trabajar en Donato Resto como Cocinero.",
				"https://web.ejemplo/invitacion#abc", "7 días");
		assertThat(c.html()).contains("href=\"https://web.ejemplo/invitacion#abc\"", "<strong>Cocinero</strong>",
				"src=\"https://web.ejemplo/logo-scandalo.png\"");
	}

	@Test
	void losNombresNoSonHtml() {
		CorreoInvitacion c = CorreoInvitacion.de("<b>Ana</b>", "Bar <script> 100%s", Rol.ENCARGADO, WEB, new TokenInvitacion("abc"));
		assertThat(c.html()).doesNotContain("<script>", "<b>Ana").contains("Bar &lt;script&gt; 100%s");
	}

	@Test
	void laBaseGuardaSoloLaHuella() {
		TokenInvitacion token = TokenInvitacion.nuevo();
		assertThat(token.valor()).hasSize(43).isNotEqualTo(TokenInvitacion.nuevo().valor());
		assertThat(token.huella()).hasSize(64).doesNotContain(token.valor());
		assertThat(new TokenInvitacion("abc").huella()).startsWith("ba7816bf");
	}

}
