package ar.com.scandalo.pp.servicio;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Cuit;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.pp.dominio.Proveedor;
import ar.com.scandalo.pp.dominio.Telefono;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Compras;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Comprobante;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.DatosGuardados;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Filtro;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.InsumoProvisto;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Opcion;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Renglon;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.Totales;

/** Proveedores, sus insumos y sus compras recientes (CU-13, PP-1, PP-2). */
@Service
public class ServicioProveedores {

	public static final String FALTA_RAZON_SOCIAL = "Escribí la razón social.";

	public static final String TELEFONO_INVALIDO = "Escribí el teléfono con código de área, por ejemplo 11 5555-1234.";

	public static final String CORREO_INVALIDO = "Escribí un correo válido.";

	public static final String EN_USO = "Un proveedor con comprobantes o pedidos no se elimina: desactivalo.";

	public static final int POR_PAGINA = 20;

	private static final int ULTIMOS = 3;

	private static final int MAYORES = 5;

	private static final int DIAS = 30;

	private static final int INSUMOS_MAXIMOS = 5000;

	/** Las facturas llevan fecha argentina, sin hora. */
	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	private static final Pattern CORREO = Pattern.compile("[^\\s@]+@[^\\s@.]+(\\.[^\\s@.]+)+");

	/** Datos del formulario tal como llegan de la web. */
	public record DatosProveedor(String razonSocial, String cuit, String telefono, String email, String rubro,
			String observaciones) {
	}

	/** {@code encontrados} cuenta los del filtro; {@code totales}, los del negocio. */
	public record Pagina(List<Renglon> proveedores, int encontrados, Totales totales) {
	}

	public record Detalle(Proveedor proveedor, List<InsumoProvisto> insumos, List<Comprobante> comprobantes,
			boolean eliminable) {
	}

	private final RepositorioProveedores proveedores;

	private final RepositorioIngredientes ingredientes;

	private final Clock reloj;

	public ServicioProveedores(RepositorioProveedores proveedores, RepositorioIngredientes ingredientes,
			Clock reloj) {
		this.proveedores = proveedores;
		this.ingredientes = ingredientes;
		this.reloj = reloj;
	}

	/** {@code estado}: ACTIVOS, INACTIVOS o vacío para todos. */
	@Transactional(readOnly = true)
	public Pagina listar(NegocioActivo negocio, String buscar, String estado, int pagina) {
		negocio.exigirRol(Rol.ENCARGADO);
		if (pagina < 1) {
			throw invalido("pagina");
		}
		Boolean activo = switch (estado) {
			case "" -> null;
			case "ACTIVOS" -> true;
			case "INACTIVOS" -> false;
			default -> throw invalido("estado");
		};
		String texto = limpiar(buscar);
		String cuit = texto.matches("[0-9\\-\\s]+") ? texto.replaceAll("\\D", "") : "";
		Filtro filtro = new Filtro(texto, cuit, activo);
		UUID n = negocio.negocioId();
		return new Pagina(proveedores.listar(n, filtro, POR_PAGINA, (pagina - 1L) * POR_PAGINA),
				proveedores.contar(n, filtro), proveedores.totales(n));
	}

	@Transactional(readOnly = true)
	public List<Opcion> activos(NegocioActivo negocio) {
		negocio.exigirRol(Rol.ENCARGADO);
		return proveedores.activos(negocio.negocioId());
	}

	@Transactional(readOnly = true)
	public Detalle ver(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		UUID n = negocio.negocioId();
		Proveedor p = proveedores.buscar(n, id).orElseThrow(ServicioProveedores::noExiste);
		return new Detalle(p, proveedores.insumos(n, id), proveedores.ultimosComprobantes(n, id, ULTIMOS),
				!proveedores.enUso(n, id));
	}

	@Transactional(readOnly = true)
	public List<Compras> compras(NegocioActivo negocio) {
		negocio.exigirRol(Rol.ENCARGADO);
		return proveedores.compras(negocio.negocioId(), LocalDate.now(reloj.withZone(ZONA)).minusDays(DIAS),
				MAYORES);
	}

	@Transactional
	public UUID crear(NegocioActivo negocio, DatosProveedor d) {
		negocio.exigirRol(Rol.ENCARGADO);
		DatosGuardados datos = validar(d);
		exigirCuitLibre(negocio, datos.cuit(), null);
		return guardar(() -> proveedores.insertar(negocio.negocioId(), datos));
	}

	@Transactional
	public void modificar(NegocioActivo negocio, UUID id, DatosProveedor d) {
		negocio.exigirRol(Rol.ENCARGADO);
		DatosGuardados datos = validar(d);
		bloquear(negocio, id);
		exigirCuitLibre(negocio, datos.cuit(), id);
		guardar(() -> {
			proveedores.modificar(negocio.negocioId(), id, datos);
			return id;
		});
	}

	@Transactional
	public void cambiarEstado(NegocioActivo negocio, UUID id, boolean activo) {
		negocio.exigirRol(Rol.ENCARGADO);
		if (!proveedores.cambiarEstado(negocio.negocioId(), id, activo)) {
			throw noExiste();
		}
	}

	/**
	 * Elimina un proveedor cargado por error.
	 * @throws ErrorDeNegocio 409 tiene comprobantes o pedidos
	 */
	@Transactional
	public void eliminar(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		bloquear(negocio, id);
		if (proveedores.enUso(negocio.negocioId(), id)) {
			throw new ErrorDeNegocio(409, EN_USO);
		}
		proveedores.eliminar(negocio.negocioId(), id);
	}

	/** Reemplaza la lista de insumos que provee (PP-2). */
	@Transactional
	public void guardarInsumos(NegocioActivo negocio, UUID id, List<UUID> insumos) {
		negocio.exigirRol(Rol.ENCARGADO);
		if (insumos.size() > INSUMOS_MAXIMOS || insumos.stream().anyMatch(Objects::isNull)) {
			throw invalido("insumos");
		}
		bloquear(negocio, id);
		Set<UUID> distintos = new LinkedHashSet<>(insumos);
		if (ingredientes.buscar(negocio.negocioId(), distintos).size() != distintos.size()) {
			throw noExiste();
		}
		proveedores.guardarInsumos(negocio.negocioId(), id, distintos);
	}

	private void bloquear(NegocioActivo negocio, UUID id) {
		proveedores.bloquear(negocio.negocioId(), id).orElseThrow(ServicioProveedores::noExiste);
	}

	private void exigirCuitLibre(NegocioActivo negocio, String cuit, UUID excepto) {
		proveedores.conCuit(negocio.negocioId(), cuit, excepto).ifPresent(otro -> {
			throw repetido(": " + otro + (otro.endsWith(".") ? "" : "."));
		});
	}

	/** Dos altas a la vez pasan la búsqueda previa; el índice único frena la segunda. */
	private static UUID guardar(Supplier<UUID> guardado) {
		try {
			return guardado.get();
		}
		catch (DuplicateKeyException e) {
			throw repetido(".");
		}
	}

	private static ErrorDeNegocio repetido(String cierre) {
		return new ErrorDeNegocio(409, "Ya tenés un proveedor con ese CUIT" + cierre, List.of("cuit"));
	}

	private static ErrorDeNegocio noExiste() {
		return new ErrorDeNegocio(404, "No existe.");
	}

	private static ErrorDeNegocio invalido(String campo) {
		return new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of(campo));
	}

	private static DatosGuardados validar(DatosProveedor d) {
		String razonSocial = opcional(d.razonSocial(), 150, "razonSocial");
		if (razonSocial == null) {
			throw new ErrorDeNegocio(400, FALTA_RAZON_SOCIAL, List.of("razonSocial"));
		}
		if (!Cuit.esValido(d.cuit())) {
			throw new ErrorDeNegocio(400, Cuit.INVALIDO, List.of("cuit"));
		}
		String telefono = limpiar(d.telefono());
		if (!telefono.isEmpty()) {
			telefono = Telefono.normalizar(telefono)
				.orElseThrow(() -> new ErrorDeNegocio(400, TELEFONO_INVALIDO, List.of("telefono")));
		}
		String email = opcional(d.email(), 254, "email");
		if (email != null && !CORREO.matcher(email).matches()) {
			throw new ErrorDeNegocio(400, CORREO_INVALIDO, List.of("email"));
		}
		return new DatosGuardados(razonSocial, new Cuit(d.cuit()).valor(), telefono.isEmpty() ? null : telefono,
				email, opcional(d.rubro(), 60, "rubro"), opcional(d.observaciones(), 300, "observaciones"));
	}

	private static String opcional(String texto, int maximo, String campo) {
		String limpio = limpiar(texto);
		if (limpio.length() > maximo) {
			throw invalido(campo);
		}
		return limpio.isEmpty() ? null : limpio;
	}

	private static String limpiar(String texto) {
		return texto == null ? "" : texto.strip().replaceAll("\\s+", " ");
	}

}
