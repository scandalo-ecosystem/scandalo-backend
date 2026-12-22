package ar.com.scandalo.comun.repositorio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.TestcontainersConfiguration;

/** El rol del panel de Supabase maneja la lista de desarrolladores y solo lee el log (V6). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class PermisosDelPanelIntegracionTest {

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void elPanelManejaLaListaPeroNoCambiaElLog() throws Exception {
		// En Supabase el rol ya existe cuando corre la migración; acá se crea y se vuelve a aplicar.
		jdbc.execute("create role postgres nologin bypassrls");
		jdbc.execute(new ClassPathResource("db/migration/V6__lista_de_desarrolladores_desde_el_panel.sql")
			.getContentAsString(StandardCharsets.UTF_8));
		jdbc.execute("set local role postgres");

		jdbc.update("insert into public.desarrolladores_aut (email) values ('panel@ejemplo.com')");
		jdbc.update("update public.desarrolladores_aut set activo = false where email = 'panel@ejemplo.com'");
		assertThat(jdbc.update("delete from public.desarrolladores_aut where email = 'panel@ejemplo.com'")).isEqualTo(1);
		assertThat(jdbc.queryForList("select * from public.log_desarrolladores")).isNotNull();
		assertThatThrownBy(() -> jdbc.update("delete from public.log_desarrolladores"))
			.hasStackTraceContaining("permission denied");
	}

}
