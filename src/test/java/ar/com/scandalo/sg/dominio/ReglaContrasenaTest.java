package ar.com.scandalo.sg.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Reglas de la contraseña del registro (SG-1, CU-01 E-2). */
class ReglaContrasenaTest {

	@Test
	void contrasenaValidaNoTieneFaltantes() {
		assertThat(ReglaContrasena.faltantes("Cocina2026")).isEmpty();
	}

	@Test
	void sieteCaracteresIndicaQueFaltaLlegarAOcho() {
		assertThat(ReglaContrasena.faltantes("Coc2026")).containsExactly(ReglaContrasena.FALTA_LARGO);
	}

	@Test
	void sinNumerosIndicaQueFaltaUnNumero() {
		assertThat(ReglaContrasena.faltantes("CocinaRica")).containsExactly(ReglaContrasena.FALTA_NUMERO);
	}

	@Test
	void sinLetrasIndicaQueFaltaUnaLetra() {
		assertThat(ReglaContrasena.faltantes("12345678")).containsExactly(ReglaContrasena.FALTA_LETRA);
	}

	@Test
	void vaciaONulaIndicaTodoLoQueFalta() {
		assertThat(ReglaContrasena.faltantes("")).containsExactly(ReglaContrasena.FALTA_LARGO,
				ReglaContrasena.FALTA_LETRA, ReglaContrasena.FALTA_NUMERO);
		assertThat(ReglaContrasena.faltantes(null)).hasSize(3);
	}

	@Test
	void aceptaLetrasConAcento() {
		assertThat(ReglaContrasena.faltantes("ñandú2026")).isEmpty();
	}

}
