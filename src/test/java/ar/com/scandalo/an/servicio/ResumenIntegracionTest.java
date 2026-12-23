package ar.com.scandalo.an.servicio;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.an.repositorio.RepositorioResumen;
import ar.com.scandalo.comun.correo.CanalCorreo;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Resumen diario por correo: a quién, qué y cuándo (CU-26, AN-3, AN-4, AN-5, CP-12). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ResumenIntegracionTest {

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private RepositorioResumen resumenes;

	@Autowired
	private PlatformTransactionManager transacciones;

	@Autowired
	private JdbcClient jdbc;

	private final List<CanalCorreo.Correo> correos = new CopyOnWriteArrayList<>();

	private CanalCorreo.CorreoNoEnviado falla;

	private String fallaCon = "";

	private final CanalCorreo canal = new CanalCorreo() {
		@Override
		public boolean configurado() {
			return true;
		}

		@Override
		public void enviar(Correo c) {
			if (falla != null && c.direccion().contains(fallaCon)) {
				throw falla;
			}
			correos.add(c);
		}
	};

	private UUID ana;

	private UUID bar;

	@BeforeEach
	void preparar() {
		// La base es compartida: los de las otras pruebas no reciben.
		jdbc.sql("update public.usuarios set recibe_resumen = false").update();
		ana = usuario("Ana");
		bar = negocio(ana, "Bar");
	}

	private UUID usuario(String nombre) {
		UUID id = UUID.randomUUID();
		usuarios.insertar(id, id + "@ejemplo.com", nombre, Instant.now());
		jdbc.sql("update public.usuarios set created_at = '2026-01-01T00:00Z' where id = :id").param("id", id).update();
		return id;
	}

	private UUID negocio(UUID dueno, String nombre) {
		return negocios.crearConDueno(dueno, new NuevoNegocio(nombre, Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
	}

	private void miembro(UUID negocio, UUID usuario, String rol) {
		jdbc.sql("insert into public.usuario_negocios (negocio_id, usuario_id, rol) values (:n, :u, :r)")
			.param("n", negocio)
			.param("u", usuario)
			.param("r", rol)
			.update();
	}

	private void alerta(UUID negocio, String tipo, String severidad, String titulo, String fecha) {
		jdbc.sql("""
				insert into public.alertas (negocio_id, tipo_alerta, nivel_severidad, titulo, mensaje, entidad_tipo,
				    entidad_id, created_at)
				values (:n, :t, :s, :titulo, 'Pasó de $ 5.627 a $ 9.999', 'INGREDIENTE', gen_random_uuid(), :f)""")
			.param("n", negocio)
			.param("t", tipo)
			.param("s", severidad)
			.param("titulo", titulo)
			.param("f", OffsetDateTime.parse(fecha))
			.update();
	}

	private void precio(UUID negocio, String titulo, String fecha) {
		alerta(negocio, "AUMENTO_PRECIO", "CRITICAL", titulo, fecha);
	}

	private ServicioResumen servicio(String momento) {
		return new ServicioResumen(resumenes, canal, Clock.fixed(Instant.parse(momento), ZoneOffset.UTC), transacciones,
				"https://web.ejemplo/");
	}

	/** Las 08:00 de la Argentina son las 11:00 UTC. */
	private void revisar(String momento) {
		servicio(momento).revisar();
	}

	private String textoDe(UUID usuario) {
		return correos.stream()
			.filter(c -> c.direccion().startsWith(usuario.toString()))
			.map(CanalCorreo.Correo::texto)
			.reduce((a, b) -> a + b)
			.orElse("");
	}

	@Test
	void an3UnoPorDiaDesdeLasOchoConLasCriticasNuevas() {
		precio(bar, "Queso", "2026-06-09T20:00:00Z");
		precio(bar, "Sal", "2026-06-10T02:00:00Z");
		precio(bar, "Vieja", "2026-06-08T02:00:00Z");
		alerta(bar, "AUMENTO_PRECIO", "WARNING", "Leve", "2026-06-10T02:00:00Z");
		precio(bar, "Resuelta", "2026-06-10T03:00:00Z");
		jdbc.sql("update public.alertas set resuelta = true where titulo = 'Resuelta'").update();

		revisar("2026-06-10T10:59:00Z");
		assertThat(correos).isEmpty();
		revisar("2026-06-10T11:05:00Z");
		assertThat(correos).hasSize(1);
		assertThat(correos.getFirst().direccion()).isEqualTo(ana + "@ejemplo.com");
		assertThat(correos.getFirst().asunto()).isEqualTo("Tenés 2 alertas críticas nuevas");
		assertThat(textoDe(ana)).contains("Bar\n- Sal\n- Queso\n", "https://web.ejemplo/reportes")
			.doesNotContain("Vieja", "Leve", "Resuelta", "$");

		// Otro servidor, o el mismo después de reiniciar; y una nueva a las 10:00.
		precio(bar, "Tarde", "2026-06-10T13:00:00Z");
		revisar("2026-06-10T18:00:00Z");
		assertThat(correos).hasSize(1);
		revisar("2026-06-11T11:05:00Z");
		assertThat(correos).hasSize(2);
		assertThat(correos.getLast().texto()).contains("- Tarde").doesNotContain("Queso");
	}

	@Test
	void an3SinNovedadesNoMandaYLoQueLlegaDespuesVaManana() {
		revisar("2026-06-10T11:05:00Z");
		precio(bar, "Tarde", "2026-06-10T13:00:00Z");
		revisar("2026-06-10T14:00:00Z");
		assertThat(correos).isEmpty();
		// Dormido hasta la tarde del día siguiente.
		revisar("2026-06-11T20:00:00Z");
		assertThat(textoDe(ana)).contains("- Tarde");
	}

	@Test
	void an3QuienSeRegistraDespuesDeLasOchoEmpiezaManana() {
		jdbc.sql("update public.usuarios set created_at = '2026-06-10T12:00Z' where id = :id").param("id", ana).update();
		precio(bar, "Queso", "2026-06-10T13:00:00Z");
		revisar("2026-06-10T14:00:00Z");
		assertThat(correos).isEmpty();
		revisar("2026-06-11T11:05:00Z");
		assertThat(correos).hasSize(1);
	}

	@Test
	void an5CadaRolRecibeLoQueVe() {
		UUID encargado = usuario("Beto");
		UUID cocinero = usuario("Caro");
		miembro(bar, encargado, "ENCARGADO");
		miembro(bar, cocinero, "COCINERO");
		alerta(bar, "MARGEN_EN_RIESGO", "CRITICAL", "Margen", "2026-06-10T02:00:00Z");
		revisar("2026-06-10T11:05:00Z");
		assertThat(correos).hasSize(1);
		assertThat(textoDe(ana)).contains("Margen");

		alerta(bar, "MARGEN_EN_RIESGO", "CRITICAL", "Otro margen", "2026-06-11T02:00:00Z");
		precio(bar, "Queso", "2026-06-11T02:00:00Z");
		revisar("2026-06-11T11:05:00Z");
		assertThat(textoDe(encargado)).contains("Queso").doesNotContain("margen");
		assertThat(textoDe(cocinero)).isEmpty();
		assertThat(correos).allSatisfy(c -> assertThat(c.html()).doesNotContain("@ejemplo.com"));
	}

	@Test
	void an4PreferenciasYVariosNegociosCp12() {
		UUID resto = negocio(ana, "Resto");
		UUID apagado = negocio(ana, "Apagado");
		UUID ajeno = negocio(usuario("Dora"), "Ajeno");
		jdbc.sql("update public.negocios set resumen_diario = false where id = :n").param("n", apagado).update();
		UUID sin = usuario("Eva");
		miembro(bar, sin, "ENCARGADO");
		jdbc.sql("update public.usuarios set recibe_resumen = false where id = :u").param("u", sin).update();
		for (UUID n : List.of(resto, apagado, ajeno, bar)) {
			precio(n, "Queso", "2026-06-10T02:00:00Z");
		}
		revisar("2026-06-10T11:05:00Z");
		assertThat(correos).filteredOn(c -> c.direccion().startsWith(ana.toString())).hasSize(1);
		assertThat(textoDe(ana)).contains("Bar\n- Queso\n\nResto\n- Queso").doesNotContain("Apagado", "Ajeno");
		assertThat(textoDe(sin)).isEmpty();
	}

	@Test
	void an3SiFallaSeReintentaConLasMismas() {
		precio(bar, "Queso", "2026-06-10T02:00:00Z");
		falla = new CanalCorreo.CorreoNoEnviado("Brevo respondió 503", true);
		revisar("2026-06-10T11:05:00Z");
		assertThat(correos).isEmpty();
		falla = null;
		revisar("2026-06-10T11:10:00Z");
		assertThat(textoDe(ana)).contains("Queso");
	}

	@Test
	void an3UnaDireccionRechazadaNoFrenaALosDemas() {
		UUID beto = usuario("Beto");
		miembro(bar, beto, "ENCARGADO");
		precio(bar, "Queso", "2026-06-10T02:00:00Z");
		falla = new CanalCorreo.CorreoNoEnviado("Brevo respondió 400", false);
		fallaCon = ana.toString();
		revisar("2026-06-10T11:05:00Z");
		assertThat(correos).singleElement().matches(c -> c.direccion().startsWith(beto.toString()));
	}

	@Test
	void an3VariosServidoresALaVezMandanUnoSolo() {
		precio(bar, "Queso", "2026-06-10T02:00:00Z");
		CompletableFuture.allOf(IntStream.range(0, 6)
			.mapToObj(i -> CompletableFuture.runAsync(() -> revisar("2026-06-10T11:05:00Z")))
			.toArray(CompletableFuture[]::new)).join();
		assertThat(correos).hasSize(1);
	}

}
