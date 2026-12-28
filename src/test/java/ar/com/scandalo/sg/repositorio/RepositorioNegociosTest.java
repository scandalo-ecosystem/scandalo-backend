package ar.com.scandalo.sg.repositorio;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.comun.seguridad.RepositorioControles;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;

/** Negocios y membresías sobre PostgreSQL en contenedor (SG-2, CP-12.1, CP-12.2). */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RepositorioNegociosTest {

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private RepositorioControles controles;

	@Autowired
	private RepositorioUsuarios usuarios;

	private UUID usuario(String nombre) {
		UUID id = UUID.randomUUID();
		usuarios.insertar(id, nombre + "-" + id + "@ejemplo.com", nombre, Instant.now());
		return id;
	}

	@Test
	void creaConElDuenoYSoloLoVeSuDueno() {
		UUID ana = usuario("ana");
		UUID beto = usuario("beto");
		UUID id = negocios.crearConDueno(ana,
				new NuevoNegocio("Donato Resto", Rubro.FOOD_TRUCK, "30-71234567-1", Moneda.USD, Plan.AVANZADO));

		var visto = negocios.buscar(ana, id).orElseThrow();
		assertThat(visto.nombre()).isEqualTo("Donato Resto");
		assertThat(visto.rubro()).isEqualTo(Rubro.FOOD_TRUCK);
		assertThat(visto.moneda()).isEqualTo(Moneda.USD);
		assertThat(visto.rol()).isEqualTo(Rol.DUENO);
		assertThat(negocios.delUsuario(ana)).extracting(n -> n.id()).containsExactly(id);

		assertThat(negocios.buscar(beto, id)).isEmpty();
		assertThat(negocios.delUsuario(beto)).isEmpty();
		assertThat(controles.leer(ana, "", id).negocio())
			.isEqualTo(new NegocioActivo(id, ana, Rol.DUENO, Plan.AVANZADO));
		assertThat(controles.leer(beto, "", id).negocio()).isNull();
	}

	@Test
	void sinCuit() {
		UUID ana = usuario("ana");
		UUID id = negocios.crearConDueno(ana, new NuevoNegocio("Bar", Rubro.BAR, null, Moneda.ARS, Plan.BASICO));
		assertThat(negocios.buscar(ana, id).orElseThrow().cuit()).isNull();
	}

}
