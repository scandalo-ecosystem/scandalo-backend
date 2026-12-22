package ar.com.scandalo.sg.servicio;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.sg.dominio.Cuit;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NegocioDelUsuario;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;

/** Alta del negocio y negocios del usuario (CU-04, SG-2). */
@Service
public class ServicioNegocios {

	public static final String FALTA_NOMBRE = "Escribí el nombre del negocio.";

	public static final String NOMBRE_LARGO = "El nombre puede tener hasta 120 caracteres.";

	public static final String CUIT_INVALIDO = "El CUIT no es válido. Revisá los 11 números.";

	/** Datos del formulario tal como llegan de la web. */
	public record DatosNegocio(String nombre, String rubro, String cuit, String moneda, String plan) {
	}

	private final RepositorioNegocios negocios;

	public ServicioNegocios(RepositorioNegocios negocios) {
		this.negocios = negocios;
	}

	/** Crea el negocio con el usuario como Dueño, en una sola transacción (SG-2). */
	@Transactional
	public NegocioDelUsuario crear(UUID usuarioId, DatosNegocio d) {
		UUID id = negocios.crearConDueno(usuarioId, validar(d));
		return negocios.buscar(usuarioId, id).orElseThrow();
	}

	public List<NegocioDelUsuario> delUsuario(UUID usuarioId) {
		return negocios.delUsuario(usuarioId);
	}

	/** CP-12.1: un negocio ajeno responde igual que uno inexistente. */
	public NegocioDelUsuario buscar(UUID usuarioId, UUID negocioId) {
		return negocios.buscar(usuarioId, negocioId).orElseThrow(() -> new ErrorDeNegocio(404, "No existe."));
	}

	static NuevoNegocio validar(DatosNegocio d) {
		String nombre = d.nombre() == null ? "" : d.nombre().strip();
		if (nombre.isEmpty()) {
			throw new ErrorDeNegocio(400, FALTA_NOMBRE, List.of("nombre"));
		}
		if (nombre.length() > 120) {
			throw new ErrorDeNegocio(400, NOMBRE_LARGO, List.of("nombre"));
		}
		String cuit = null;
		if (d.cuit() != null && !d.cuit().isBlank()) {
			if (!Cuit.esValido(d.cuit())) {
				throw new ErrorDeNegocio(400, CUIT_INVALIDO, List.of("cuit"));
			}
			cuit = new Cuit(d.cuit()).valor();
		}
		List<String> invalidos = new ArrayList<>();
		Rubro rubro = valor(Rubro.class, d.rubro(), "rubro", invalidos);
		Moneda moneda = d.moneda() == null || d.moneda().isBlank() ? Moneda.POR_DEFECTO
				: valor(Moneda.class, d.moneda(), "moneda", invalidos);
		Plan plan = valor(Plan.class, d.plan(), "plan", invalidos);
		if (!invalidos.isEmpty()) {
			throw new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, invalidos);
		}
		return new NuevoNegocio(nombre, rubro, cuit, moneda, plan);
	}

	private static <E extends Enum<E>> E valor(Class<E> tipo, String texto, String campo, List<String> invalidos) {
		return Arrays.stream(tipo.getEnumConstants())
			.filter(e -> e.name().equals(texto))
			.findFirst()
			.orElseGet(() -> {
				invalidos.add(campo);
				return null;
			});
	}

}
