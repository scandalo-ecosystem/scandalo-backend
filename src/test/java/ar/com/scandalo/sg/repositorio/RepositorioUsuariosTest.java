package ar.com.scandalo.sg.repositorio;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import ar.com.scandalo.TestcontainersConfiguration;

/** Usuarios del registro sobre PostgreSQL en contenedor (SG-1, SG-1.3). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RepositorioUsuariosTest {

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private JdbcClient jdbc;

	@Test
	void insertaConElConsentimientoYEncuentraElCorreoSinDistinguirMayusculas() {
		UUID id = UUID.randomUUID();
		Instant consentimiento = Instant.parse("2026-12-21T15:00:00Z");
		String correo = "ana-" + id + "@ejemplo.com";

		usuarios.insertar(id, correo, "Ana Pérez", consentimiento);

		assertThat(usuarios.existeCorreo(correo.toUpperCase())).isTrue();
		OffsetDateTime guardado = jdbc.sql("select consentimiento_at from public.usuarios where id = :id")
			.param("id", id)
			.query(OffsetDateTime.class)
			.single();
		assertThat(guardado.toInstant()).isEqualTo(consentimiento);
	}

	@Test
	void correoInexistente() {
		assertThat(usuarios.existeCorreo("nadie-" + UUID.randomUUID() + "@ejemplo.com")).isFalse();
	}

	@Test
	void reintentoConElMismoIdNoDuplica() {
		UUID id = UUID.randomUUID();
		String correo = "reintento-" + id + "@ejemplo.com";
		usuarios.insertar(id, correo, "Ana", Instant.now());
		usuarios.insertar(id, correo, "Ana", Instant.now());

		assertThat(jdbc.sql("select count(*) from public.usuarios where id = :id").param("id", id)
			.query(Integer.class).single()).isEqualTo(1);
	}

	@Test
	void buscaPorId() {
		UUID id = UUID.randomUUID();
		String correo = "buscar-" + id + "@ejemplo.com";
		usuarios.insertar(id, correo, "Ana", Instant.now());

		assertThat(usuarios.buscar(id)).contains(new RepositorioUsuarios.Usuario(id, correo, "Ana", null));
		assertThat(usuarios.buscar(UUID.randomUUID())).isEmpty();
	}

}
