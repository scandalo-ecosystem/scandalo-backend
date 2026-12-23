package ar.com.scandalo.comun.repositorio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import ar.com.scandalo.TestcontainersConfiguration;

/**
 * Esquema de las 20 tablas (07b-esquema-de-datos.md, Diseño 4.6 y 4.7) y las 2 de la versión de prueba, aplicado por Flyway
 * sobre PostgreSQL 17 en contenedor. Cambio esquema-inicial de la iteración 0.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class EsquemaIntegracionTest {

	private static final List<String> TABLAS = List.of("negocios", "usuarios", "usuario_negocios", "invitaciones",
			"intentos_ingreso", "alertas", "tareas_ocr", "proveedores", "proveedores_ingredientes", "comprobantes",
			"comprobante_items", "historial_precios", "ingredientes", "platos", "plato_items",
			"historial_costos_plato", "ventas", "movimientos_stock", "pedidos_proveedor", "pedido_items",
			// Técnicas de la versión de prueba (acceso-desarrolladores), fuera de Diseño.
			"desarrolladores_aut", "log_desarrolladores");

	@Autowired
	private JdbcTemplate jdbc;

	// ---------- Estructura ----------

	@Test
	void existenLasTablasEnPublic() {
		List<String> tablas = jdbc.queryForList(
				"select table_name from information_schema.tables where table_schema = 'public' and table_type = 'BASE TABLE'",
				String.class);
		assertThat(tablas).containsExactlyInAnyOrderElementsOf(TABLAS);
	}

	@Test
	void elHistorialDeFlywayQuedaFueraDePublic() {
		Integer enFlyway = jdbc.queryForObject(
				"select count(*) from information_schema.tables where table_schema = 'flyway' and table_name = 'flyway_schema_history'",
				Integer.class);
		assertThat(enFlyway).isEqualTo(1);
	}

	@Test
	void todasLasTablasTienenRlsActivoYNingunaPolitica() {
		List<Map<String, Object>> filas = jdbc.queryForList(
				"select c.relname, c.relrowsecurity from pg_class c join pg_namespace n on n.oid = c.relnamespace "
						+ "where n.nspname = 'public' and c.relkind = 'r'");
		assertThat(filas).hasSize(TABLAS.size()).allSatisfy(f -> assertThat(f.get("relrowsecurity")).isEqualTo(true));
		Integer politicas = jdbc.queryForObject("select count(*) from pg_policies where schemaname = 'public'",
				Integer.class);
		assertThat(politicas).isZero();
	}

	@Test
	void lasTablasPrincipalesTienenIndicePorNegocio() {
		List<String> conNegocio = jdbc.queryForList(
				"select table_name from information_schema.columns where table_schema = 'public' and column_name = 'negocio_id'",
				String.class);
		for (String tabla : conNegocio) {
			Integer indices = jdbc.queryForObject(
					"select count(*) from pg_indexes where schemaname = 'public' and tablename = ? and indexdef like '%(negocio_id%'",
					Integer.class, tabla);
			assertThat(indices).as("índice por negocio_id en %s", tabla).isPositive();
		}
	}

	@Test
	void laColaOcrTieneIndicePorEstadoYFecha() {
		Integer indices = jdbc.queryForObject(
				"select count(*) from pg_indexes where tablename = 'tareas_ocr' and indexdef like '%(estado, created_at)%'",
				Integer.class);
		assertThat(indices).isEqualTo(1);
	}

	// ---------- Valores por defecto ----------

	@Test
	void negocioConAvisosActivosUmbralDe5YPesos() {
		UUID negocio = negocio();
		Map<String, Object> fila = jdbc.queryForMap(
				"select alerta_precio, alerta_margen, alerta_stock, resumen_diario, umbral_aumento_pct, moneda_defecto from negocios where id = ?",
				negocio);
		assertThat(fila).containsEntry("alerta_precio", true)
			.containsEntry("alerta_margen", true)
			.containsEntry("alerta_stock", true)
			.containsEntry("resumen_diario", true)
			.containsEntry("moneda_defecto", "ARS");
		assertThat(fila.get("umbral_aumento_pct").toString()).isEqualTo("5.00");
	}

	@Test
	void ingredienteYPlatoQuedanEnOtrosYElPlatoActivo() {
		UUID negocio = negocio();
		UUID ingrediente = ingrediente(negocio, "Harina 000");
		UUID plato = plato(negocio, "Milanesa napolitana");
		assertThat(jdbc.queryForObject("select categoria from ingredientes where id = ?", String.class, ingrediente))
			.isEqualTo("OTROS");
		Map<String, Object> fila = jdbc.queryForMap("select categoria, activo, ruta_foto, precio_carta from platos where id = ?",
				plato);
		assertThat(fila).containsEntry("categoria", "OTROS").containsEntry("activo", true);
		assertThat(fila.get("ruta_foto")).isNull();
		assertThat(fila.get("precio_carta")).isNull();
	}

	@Test
	void pedidoConEntregaPagoYObservacionesOpcionales() {
		UUID negocio = negocio();
		UUID proveedor = proveedor(negocio);
		UUID pedido = UUID.randomUUID();
		jdbc.update("insert into pedidos_proveedor (id, negocio_id, proveedor_id, estado, total_estimado, creado_por) "
				+ "values (?, ?, ?, 'BORRADOR', 0, ?)", pedido, negocio, proveedor, usuario());
		jdbc.update("update pedidos_proveedor set fecha_entrega = current_date + 2, forma_pago = 'CUENTA_CORRIENTE', "
				+ "observaciones = 'Entregar antes de las 11' where id = ?", pedido);
		assertThat(jdbc.queryForObject("select forma_pago from pedidos_proveedor where id = ?", String.class, pedido))
			.isEqualTo("CUENTA_CORRIENTE");
	}

	// ---------- Restricciones CHECK ----------

	@Test
	void rechazaValoresFueraDeLasEnumeraciones() {
		UUID negocio = negocio();
		rechaza("insert into ingredientes (negocio_id, nombre, categoria, unidad_medida) values (?, 'Perejil', ' ', 'KG')",
				negocio);
		rechaza("insert into ingredientes (negocio_id, nombre, unidad_medida) values (?, 'Perejil', 'ATADO')", negocio);
		rechaza("insert into platos (negocio_id, nombre, categoria, rendimiento_porciones, margen_objetivo_pct) "
				+ "values (?, 'Flan', 'DULCES', 1, 60)", negocio);
		rechaza("insert into negocios (nombre, tipo_rubro, plan) values ('Otro', 'Bar', 'PREMIUM')");
		UUID proveedor = proveedor(negocio);
		rechaza("insert into pedidos_proveedor (negocio_id, proveedor_id, estado, total_estimado, forma_pago, creado_por) "
				+ "values (?, ?, 'BORRADOR', 0, 'CHEQUE', ?)", negocio, proveedor, usuario());
	}

	@Test
	void rechazaRangosDeLosRequisitos() {
		UUID negocio = negocio();
		rechaza("insert into platos (negocio_id, nombre, rendimiento_porciones, margen_objetivo_pct) values (?, 'A', 1, 96)",
				negocio);
		rechaza("insert into platos (negocio_id, nombre, rendimiento_porciones, margen_objetivo_pct) values (?, 'B', 0, 60)",
				negocio);
		rechaza("update negocios set umbral_aumento_pct = 101 where id = ?", negocio);
		UUID plato = plato(negocio, "Milanesa");
		UUID ingrediente = ingrediente(negocio, "Carne");
		rechaza("insert into plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma) "
				+ "values (?, ?, 0, 'KG', 10)", plato, ingrediente);
		rechaza("insert into plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma) "
				+ "values (?, ?, 0.2, 'KG', 100)", plato, ingrediente);
		rechaza("insert into tareas_ocr (negocio_id, usuario_id, tipo_documento, ruta_archivo, estado, intentos) "
				+ "values (?, ?, 'COMPROBANTE', 'x.jpg', 'PENDIENTE', 4)", negocio, usuario());
	}

	@Test
	void comprobanteConfirmadoNecesitaSusDatos() {
		UUID negocio = negocio();
		rechaza("insert into comprobantes (negocio_id, tipo, estado, origen) values (?, 'FACTURA', 'CONFIRMADO', 'MANUAL')",
				negocio);
		jdbc.update("insert into comprobantes (negocio_id, tipo, estado, origen, ruta_archivo) "
				+ "values (?, 'FACTURA', 'EN_PROCESO', 'OCR', 'comprobantes/a.jpg')", negocio);
	}

	@Test
	void soloLaFacturaConfirmadaNecesitaTotal() {
		UUID negocio = negocio();
		String sql = "insert into comprobantes (negocio_id, proveedor_id, tipo, numero_comprobante, fecha_emision, estado, origen) "
				+ "values (?, ?, ?, 'R-1', current_date, 'CONFIRMADO', 'OCR')";
		UUID proveedor = proveedor(negocio);
		rechaza(sql, negocio, proveedor, "FACTURA");
		jdbc.update(sql, negocio, proveedor, "REMITO");
	}

	@Test
	void movimientoDeStockConUnSoloOrigen() {
		UUID negocio = negocio();
		UUID ingrediente = ingrediente(negocio, "Aceite de oliva");
		rechaza("insert into movimientos_stock (negocio_id, ingrediente_id, tipo_movimiento, cantidad, stock_resultante) "
				+ "values (?, ?, 'AJUSTE_MERMA', -1, 0)", negocio, ingrediente);
		jdbc.update("insert into movimientos_stock (negocio_id, ingrediente_id, tipo_movimiento, cantidad, stock_resultante, motivo) "
				+ "values (?, ?, 'AJUSTE_MERMA', -1, 0, 'Vencimiento')", negocio, ingrediente);
	}

	@Test
	void unaVentaPorPlatoYDiaDesdeCero() {
		UUID negocio = negocio();
		UUID plato = jdbc.queryForObject("insert into platos (negocio_id, nombre, rendimiento_porciones, margen_objetivo_pct) "
				+ "values (?, 'Pizza', 1, 65) returning id", UUID.class, negocio);
		UUID usuario = usuario();
		String sql = "insert into ventas (negocio_id, plato_id, cantidad, usuario_id) values (?, ?, ?, ?)";
		rechaza(sql, negocio, plato, -1, usuario);
		jdbc.update(sql, negocio, plato, 0, usuario);
		rechaza(sql, negocio, plato, 1, usuario);
	}

	@Test
	void pedidoEnviadoNecesitaCanal() {
		UUID negocio = negocio();
		rechaza("insert into pedidos_proveedor (negocio_id, proveedor_id, estado, total_estimado, creado_por) "
				+ "values (?, ?, 'ENVIADO', 0, ?)", negocio, proveedor(negocio), usuario());
	}

	// ---------- Unicidad e integridad ----------

	@Test
	void unComprobanteConfirmadoNoSeRepite() {
		UUID negocio = negocio();
		UUID proveedor = proveedor(negocio);
		String sql = "insert into comprobantes (negocio_id, proveedor_id, tipo, numero_comprobante, fecha_emision, monto_total, estado, origen) "
				+ "values (?, ?, 'FACTURA', 'MM-002154', current_date, 32150.00, ?, 'OCR')";
		jdbc.update(sql, negocio, proveedor, "POR_REVISAR");
		jdbc.update(sql, negocio, proveedor, "POR_REVISAR");
		jdbc.update(sql, negocio, proveedor, "CONFIRMADO");
		rechaza(sql, negocio, proveedor, "CONFIRMADO");
	}

	@Test
	void nombresUnicosPorNegocio() {
		UUID negocio = negocio();
		ingrediente(negocio, "Queso mozzarella");
		rechaza("insert into ingredientes (negocio_id, nombre, unidad_medida) values (?, 'Queso mozzarella', 'KG')", negocio);
		ingrediente(negocio(), "Queso mozzarella");
		usuarioNegocio(negocio);
	}

	@Test
	void unIngredienteEnUnaRecetaNoSeBorra() {
		UUID negocio = negocio();
		UUID ingrediente = ingrediente(negocio, "Pan rallado");
		UUID plato = plato(negocio, "Suprema");
		jdbc.update("insert into plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma) "
				+ "values (?, ?, 0.1, 'KG', 0)", plato, ingrediente);
		rechaza("delete from ingredientes where id = ?", ingrediente);
	}

	@Test
	void losRenglonesSeBorranConSuCabecera() {
		UUID negocio = negocio();
		UUID plato = plato(negocio, "Ravioles");
		jdbc.update("insert into plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma) "
				+ "values (?, ?, 0.3, 'KG', 5)", plato, ingrediente(negocio, "Ricota"));
		jdbc.update("delete from platos where id = ?", plato);
		assertThat(jdbc.queryForObject("select count(*) from plato_items where plato_id = ?", Integer.class, plato))
			.isZero();
	}

	// ---------- Acceso (Arquitectura 2.4, CP-12.3) ----------

	@Test
	void laApiPublicaNoVeDatosYElBackendSi() {
		UUID negocio = negocio();
		jdbc.execute("do $$ begin if not exists (select from pg_roles where rolname = 'anon') then create role anon nologin; end if; end $$");
		jdbc.execute("grant usage on schema public to anon");
		jdbc.execute("grant select on all tables in schema public to anon");

		Integer comoAnon = contarNegociosComo("anon");
		Integer comoBackend = contarNegociosComo("scandalo_backend");

		assertThat(comoAnon).isZero();
		assertThat(comoBackend).isPositive();
		assertThat(jdbc.queryForObject("select count(*) from negocios where id = ?", Integer.class, negocio)).isOne();
	}

	@Test
	void elRolDelBackendSalteaRlsYNoTieneIngreso() {
		Map<String, Object> rol = jdbc
			.queryForMap("select rolbypassrls, rolcanlogin, rolsuper from pg_roles where rolname = 'scandalo_backend'");
		assertThat(rol).containsEntry("rolbypassrls", true).containsEntry("rolcanlogin", false).containsEntry("rolsuper", false);
	}

	// ---------- Ayudas ----------

	private Integer contarNegociosComo(String rol) {
		return jdbc.execute((ConnectionCallback<Integer>) con -> {
			try (var st = con.createStatement()) {
				st.execute("set role " + rol);
				try (var rs = st.executeQuery("select count(*) from public.negocios")) {
					rs.next();
					return rs.getInt(1);
				}
				finally {
					st.execute("reset role");
				}
			}
		});
	}

	private void rechaza(String sql, Object... parametros) {
		assertThatThrownBy(() -> jdbc.update(sql, parametros)).as(sql).isInstanceOf(DataIntegrityViolationException.class);
	}

	private UUID negocio() {
		return jdbc.queryForObject(
				"insert into negocios (nombre, tipo_rubro, plan) values ('Donato Resto', 'Restaurante', 'AVANZADO') returning id",
				UUID.class);
	}

	private UUID usuario() {
		UUID id = UUID.randomUUID();
		jdbc.update("insert into usuarios (id, email, nombre, consentimiento_at) values (?, ?, 'Chef Donato', now())", id,
				id + "@prueba.local");
		return id;
	}

	private void usuarioNegocio(UUID negocio) {
		UUID usuario = usuario();
		jdbc.update("insert into usuario_negocios (usuario_id, negocio_id, rol) values (?, ?, 'DUENO')", usuario, negocio);
		rechaza("insert into usuario_negocios (usuario_id, negocio_id, rol) values (?, ?, 'ENCARGADO')", usuario, negocio);
	}

	private UUID proveedor(UUID negocio) {
		return jdbc.queryForObject("insert into proveedores (negocio_id, razon_social, cuit) "
				+ "values (?, 'Mayorista Central', '30-44556677-4') returning id", UUID.class, negocio);
	}

	private UUID ingrediente(UUID negocio, String nombre) {
		return jdbc.queryForObject(
				"insert into ingredientes (negocio_id, nombre, unidad_medida) values (?, ?, 'KG') returning id", UUID.class,
				negocio, nombre);
	}

	private UUID plato(UUID negocio, String nombre) {
		return jdbc.queryForObject("insert into platos (negocio_id, nombre, rendimiento_porciones, margen_objetivo_pct) "
				+ "values (?, ?, 1, 65) returning id", UUID.class, negocio, nombre);
	}

}
