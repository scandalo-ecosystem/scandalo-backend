package ar.com.scandalo.sg.servicio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NegocioDelUsuario;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.servicio.ServicioNegocios.DatosNegocio;

/** Alta del negocio (CU-04, SG-2) y búsqueda aislada (CP-12.1). */
class ServicioNegociosTest {

	private static final UUID USUARIO = UUID.randomUUID();

	private static final UUID NEGOCIO = UUID.randomUUID();

	private final RepositorioNegocios repo = mock(RepositorioNegocios.class);

	private final ServicioNegocios servicio = new ServicioNegocios(repo);

	private static DatosNegocio datos(String nombre, String cuit) {
		return new DatosNegocio(nombre, "RESTAURANTE", cuit, "ARS", "AVANZADO");
	}

	@Test
	void sg2CreaConElDuenoYDevuelveElNegocio() {
		NegocioDelUsuario creado = new NegocioDelUsuario(NEGOCIO, "Donato Resto", Rubro.RESTAURANTE, "30-71234567-1",
				Moneda.ARS, Plan.AVANZADO, Rol.DUENO);
		when(repo.crearConDueno(any(), any())).thenReturn(NEGOCIO);
		when(repo.buscar(USUARIO, NEGOCIO)).thenReturn(Optional.of(creado));

		assertThat(servicio.crear(USUARIO, datos("  Donato Resto ", "30712345671"))).isEqualTo(creado);
		verify(repo).crearConDueno(USUARIO, new NuevoNegocio("Donato Resto", Rubro.RESTAURANTE, "30-71234567-1",
				Moneda.ARS, Plan.AVANZADO));
	}

	@Test
	void cuitOpcionalYMonedaPorDefecto() {
		NuevoNegocio n = ServicioNegocios.validar(new DatosNegocio("Bar", "BAR", " ", null, "BASICO"));
		assertThat(n.cuit()).isNull();
		assertThat(n.moneda()).isEqualTo(Moneda.ARS);
	}

	@Test
	void sinNombre() {
		assertThatThrownBy(() -> servicio.crear(USUARIO, datos("  ", null))).isInstanceOf(ErrorDeNegocio.class)
			.hasMessage("Escribí el nombre del negocio.");
		assertThatThrownBy(() -> ServicioNegocios.validar(datos(null, null))).hasMessage(ServicioNegocios.FALTA_NOMBRE);
		verify(repo, never()).crearConDueno(any(), any());
	}

	@Test
	void nombreLargo() {
		assertThatThrownBy(() -> ServicioNegocios.validar(datos("x".repeat(121), null)))
			.hasMessage("El nombre puede tener hasta 120 caracteres.");
	}

	@Test
	void cuitInvalido() {
		assertThatThrownBy(() -> ServicioNegocios.validar(datos("Donato Resto", "30-71234567-9")))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> {
				assertThat(e.estado()).isEqualTo(400);
				assertThat(e.detalles()).containsExactly("cuit");
			})
			.hasMessage("El CUIT no es válido. Revisá los 11 números.");
	}

	@Test
	void rubroMonedaYPlanDesconocidos() {
		assertThatThrownBy(() -> ServicioNegocios.validar(new DatosNegocio("Bar", "PARRILLA", null, "EUR", null)))
			.isInstanceOfSatisfying(ErrorDeNegocio.class,
					e -> assertThat(e.detalles()).containsExactly("rubro", "moneda", "plan"))
			.hasMessage("Revisá los datos ingresados.");
	}

	@Test
	void cp121NegocioAjenoEs404() {
		when(repo.buscar(USUARIO, NEGOCIO)).thenReturn(Optional.empty());
		assertThatThrownBy(() -> servicio.buscar(USUARIO, NEGOCIO))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(404));
	}

	@Test
	void listaLosDelUsuario() {
		when(repo.delUsuario(USUARIO)).thenReturn(List.of());
		assertThat(servicio.delUsuario(USUARIO)).isEmpty();
	}

}
