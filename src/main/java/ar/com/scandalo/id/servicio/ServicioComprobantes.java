package ar.com.scandalo.id.servicio;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import ar.com.scandalo.comun.archivos.AlmacenArchivos;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.Bucket;
import ar.com.scandalo.comun.archivos.TipoArchivo;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.id.dominio.ComprobanteEliminado;
import ar.com.scandalo.id.dominio.EstadoComprobante;
import ar.com.scandalo.id.dominio.TipoComprobante;
import ar.com.scandalo.id.repositorio.RepositorioComprobantes;
import ar.com.scandalo.id.repositorio.RepositorioComprobantes.Descartable;
import ar.com.scandalo.id.repositorio.RepositorioComprobantes.Filtro;
import ar.com.scandalo.id.repositorio.RepositorioComprobantes.Renglon;
import ar.com.scandalo.pp.dominio.Proveedor;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores;

/** Carga de facturas y remitos y lista de comprobantes (CU-08, ID-1, ID-5). */
@Service
public class ServicioComprobantes {

	public static final String ARCHIVO_INVALIDO = ManejadorDeErrores.ARCHIVO_MUY_GRANDE;

	public static final String DEMASIADOS = "Podés subir hasta 10 archivos por vez.";

	public static final String NO_SE_SUBIO = "No pudimos subir los archivos. Revisá tu conexión y volvé a intentar.";

	public static final String NO_SE_ABRIO = "No pudimos abrir el archivo. Volvé a intentar.";

	public static final String NO_SE_DESCARTA = "Solo podés descartar un comprobante por revisar o con error.";

	public static final String FECHAS_AL_REVES = "La fecha «desde» no puede ser posterior a «hasta».";

	public static final int ARCHIVOS_MAXIMOS = 10;

	public static final int POR_PAGINA = 8;

	private static final Set<EstadoComprobante> DESCARTABLES = EnumSet.of(EstadoComprobante.POR_REVISAR,
			EstadoComprobante.CON_ERROR);

	private static final Logger log = LoggerFactory.getLogger(ServicioComprobantes.class);

	public record Pagina(List<Renglon> comprobantes, int encontrados) {
	}

	private final RepositorioComprobantes comprobantes;

	private final RepositorioProveedores proveedores;

	private final AlmacenArchivos almacen;

	private final LectorOcr lector;

	private final ApplicationEventPublisher eventos;

	private final TransactionTemplate transaccion;

	public ServicioComprobantes(RepositorioComprobantes comprobantes, RepositorioProveedores proveedores,
			AlmacenArchivos almacen, LectorOcr lector, ApplicationEventPublisher eventos,
			PlatformTransactionManager transacciones) {
		this.comprobantes = comprobantes;
		this.proveedores = proveedores;
		this.almacen = almacen;
		this.lector = lector;
		this.eventos = eventos;
		this.transaccion = new TransactionTemplate(transacciones);
	}

	/**
	 * Guarda todos los archivos o ninguno. Sin transacción durante la subida, que puede tardar: así no
	 * retiene una conexión a la base.
	 */
	public List<UUID> cargar(NegocioActivo negocio, String tipo, UUID proveedorId, List<Resource> archivos) {
		negocio.exigirRol(Rol.ENCARGADO);
		TipoComprobante elegido = valor(TipoComprobante.class, tipo, "tipo");
		if (archivos.isEmpty()) {
			throw invalido("archivos");
		}
		if (archivos.size() > ARCHIVOS_MAXIMOS) {
			throw new ErrorDeNegocio(400, DEMASIADOS);
		}
		List<TipoArchivo> tipos = archivos.stream().map(ServicioComprobantes::reconocer).toList();
		if (proveedorId != null) {
			proveedores.buscar(negocio.negocioId(), proveedorId)
				.filter(Proveedor::activo)
				.orElseThrow(ServicioComprobantes::noExiste);
		}
		List<String> rutas = tipos.stream()
			.map(t -> negocio.negocioId() + "/" + UUID.randomUUID() + "." + t.extension())
			.toList();
		List<String> subidas = new ArrayList<>();
		try {
			for (int i = 0; i < rutas.size(); i++) {
				// Se anota antes: si la respuesta se pierde, el archivo puede haber quedado.
				subidas.add(rutas.get(i));
				almacen.guardar(Bucket.COMPROBANTES, rutas.get(i), archivos.get(i), tipos.get(i));
			}
			List<UUID> ids = transaccion.execute(estado -> IntStream.range(0, rutas.size())
				.mapToObj(i -> comprobantes.insertarPendiente(negocio.negocioId(), negocio.usuarioId(), elegido,
						proveedorId, rutas.get(i)))
				.toList());
			lector.despertar();
			return ids;
		}
		catch (RuntimeException e) {
			deshacer(subidas);
			log.error("No se pudo guardar una carga de {} archivos", rutas.size(), e);
			throw new ErrorDeNegocio(503, NO_SE_SUBIO);
		}
	}

	/** {@code desde} y {@code hasta} incluyen esos días; null no filtra. */
	@Transactional(readOnly = true)
	public Pagina listar(NegocioActivo negocio, String buscar, String estado, LocalDate desde, LocalDate hasta,
			UUID proveedorId, int pagina) {
		negocio.exigirRol(Rol.ENCARGADO);
		if (pagina < 1) {
			throw invalido("pagina");
		}
		if (desde != null && hasta != null && desde.isAfter(hasta)) {
			throw new ErrorDeNegocio(400, FECHAS_AL_REVES, List.of("desde"));
		}
		Filtro filtro = new Filtro(buscar.strip().replaceAll("\\s+", " "),
				estado.isEmpty() ? null : valor(EstadoComprobante.class, estado, "estado"), desde, hasta, proveedorId);
		UUID n = negocio.negocioId();
		return new Pagina(comprobantes.listar(n, filtro, POR_PAGINA, (pagina - 1L) * POR_PAGINA),
				comprobantes.contar(n, filtro));
	}

	/** Enlace temporal al archivo original. */
	public String enlace(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		String ruta = comprobantes.archivo(negocio.negocioId(), id).orElseThrow(ServicioComprobantes::noExiste);
		try {
			return almacen.enlace(Bucket.COMPROBANTES, ruta);
		}
		catch (AlmacenArchivos.NoDisponible e) {
			log.error("No se pudo abrir el archivo del comprobante {}", id, e);
			throw new ErrorDeNegocio(503, NO_SE_ABRIO);
		}
	}

	/**
	 * Borra un comprobante que todavía no afectó costos ni stock (ID-2.1). El archivo va último: si falla,
	 * queda sin dueño en el almacenamiento, pero el usuario ya no lo ve.
	 */
	public void descartar(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		String archivo = transaccion.execute(estado -> {
			Descartable c = comprobantes.bloquear(negocio.negocioId(), id)
				.orElseThrow(ServicioComprobantes::noExiste);
			if (!DESCARTABLES.contains(c.estado())) {
				throw new ErrorDeNegocio(409, NO_SE_DESCARTA);
			}
			comprobantes.borrar(negocio.negocioId(), id, c.tarea());
			eventos.publishEvent(new ComprobanteEliminado(negocio.negocioId(), id));
			return c.archivo();
		});
		if (archivo != null) {
			deshacer(List.of(archivo));
		}
	}

	private void deshacer(List<String> rutas) {
		try {
			almacen.borrar(Bucket.COMPROBANTES, rutas);
		}
		catch (RuntimeException e) {
			log.error("Quedaron archivos sin comprobante: {}", rutas, e);
		}
	}

	private static TipoArchivo reconocer(Resource archivo) {
		try {
			return TipoArchivo.de(archivo).orElseThrow(() -> rechazado(archivo));
		}
		catch (IOException e) {
			log.warn("No se pudo leer un archivo recibido", e);
			throw rechazado(archivo);
		}
	}

	/** Lleva el nombre para que la web marque cuál fue; no se guarda. */
	private static ErrorDeNegocio rechazado(Resource archivo) {
		String nombre = archivo.getFilename();
		return new ErrorDeNegocio(400, ARCHIVO_INVALIDO, nombre == null ? List.of() : List.of(nombre));
	}

	private static <E extends Enum<E>> E valor(Class<E> tipo, String texto, String campo) {
		return Arrays.stream(tipo.getEnumConstants())
			.filter(e -> e.name().equals(texto))
			.findFirst()
			.orElseThrow(() -> invalido(campo));
	}

	private static ErrorDeNegocio noExiste() {
		return new ErrorDeNegocio(404, "No existe.");
	}

	private static ErrorDeNegocio invalido(String campo) {
		return new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of(campo));
	}

}
