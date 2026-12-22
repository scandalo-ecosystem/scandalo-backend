package ar.com.scandalo.sg.repositorio;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.sg.dominio.RegistroIntentos;

/** Intentos de ingreso sobre PostgreSQL en contenedor (SG-3.1). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class RepositorioIntentosIngresoTest {

	@Autowired
	private RepositorioIntentosIngreso intentos;

	@Test
	void correoNuevoEmpiezaEn0() {
		assertThat(intentos.bloquearFila("nuevo-" + UUID.randomUUID() + "@ejemplo.com"))
			.isEqualTo(RegistroIntentos.nuevo());
	}

	@Test
	void guardaYLeeElContadorYElBloqueo() {
		String correo = "bloqueo-" + UUID.randomUUID() + "@ejemplo.com";
		Instant hasta = Instant.parse("2026-12-21T21:35:00Z").truncatedTo(ChronoUnit.MICROS);
		intentos.bloquearFila(correo);

		intentos.guardar(correo, new RegistroIntentos(5, hasta), Instant.now());

		assertThat(intentos.bloquearFila(correo)).isEqualTo(new RegistroIntentos(5, hasta));
	}

	@Test
	void sg4ReiniciarBorraElBloqueo() {
		String correo = "reinicio-" + UUID.randomUUID() + "@ejemplo.com";
		intentos.bloquearFila(correo);
		intentos.guardar(correo, new RegistroIntentos(5, Instant.now().plusSeconds(900)), Instant.now());

		intentos.reiniciar(correo);

		assertThat(intentos.bloquearFila(correo)).isEqualTo(RegistroIntentos.nuevo());
	}

}
