package ar.com.scandalo.sg.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

/** Bloqueo por intentos fallidos (SG-3.1, CP-01.2 a CP-01.5). */
class RegistroIntentosTest {

	private static final Instant T0 = Instant.parse("2026-12-21T21:20:00Z");

	@Test
	void cp0102PrimerFalloDejaElContadorEn1() {
		RegistroIntentos r = RegistroIntentos.nuevo().registrarFallo(T0);
		assertThat(r.intentosFallidos()).isEqualTo(1);
		assertThat(r.bloqueado(T0)).isFalse();
	}

	@Test
	void cp0103CuatroFallosYDespuesCorrectoVuelveA0() {
		RegistroIntentos r = RegistroIntentos.nuevo();
		for (int i = 0; i < 4; i++) {
			r = r.registrarFallo(T0);
		}
		assertThat(r.intentosFallidos()).isEqualTo(4);
		assertThat(r.bloqueado(T0)).isFalse();
		assertThat(r.reiniciar().intentosFallidos()).isZero();
	}

	@Test
	void cp0104QuintoFalloBloquea15Minutos() {
		RegistroIntentos r = RegistroIntentos.nuevo();
		for (int i = 0; i < 5; i++) {
			r = r.registrarFallo(T0);
		}
		assertThat(r.bloqueadoHasta()).isEqualTo(T0.plus(Duration.ofMinutes(15)));
		assertThat(r.bloqueado(T0.plus(Duration.ofMinutes(14)))).isTrue();
	}

	@Test
	void cp0105A15MinutosYaNoEstaBloqueadoYElContadorVuelveA0() {
		RegistroIntentos r = RegistroIntentos.nuevo();
		for (int i = 0; i < 5; i++) {
			r = r.registrarFallo(T0);
		}
		Instant despues = T0.plus(Duration.ofMinutes(15));
		assertThat(r.bloqueado(despues)).isFalse();
		assertThat(r.vigente(despues).intentosFallidos()).isZero();
		assertThat(r.vigente(despues).bloqueadoHasta()).isNull();
	}

	@Test
	void unFalloDespuesDelBloqueoVencidoEmpiezaDe1() {
		RegistroIntentos r = new RegistroIntentos(5, T0);
		assertThat(r.vigente(T0.plusSeconds(1)).registrarFallo(T0.plusSeconds(1)).intentosFallidos()).isEqualTo(1);
	}

	@Test
	void mientrasEstaBloqueadoVigenteNoCambiaNada() {
		RegistroIntentos r = new RegistroIntentos(5, T0.plusSeconds(60));
		assertThat(r.vigente(T0)).isEqualTo(r);
	}

}
