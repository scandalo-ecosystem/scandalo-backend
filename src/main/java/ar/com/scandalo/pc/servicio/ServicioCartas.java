package ar.com.scandalo.pc.servicio;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.dao.DuplicateKeyException;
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
import ar.com.scandalo.id.servicio.LectorOcr;
import ar.com.scandalo.id.servicio.ServicioComprobantes;
import ar.com.scandalo.pc.dominio.Carta;
import ar.com.scandalo.pc.dominio.Carta.Estado;
import ar.com.scandalo.pc.dominio.Carta.Revisado;
import ar.com.scandalo.pc.dominio.CategoriaPlato;
import ar.com.scandalo.pc.repositorio.RepositorioCartas;
import ar.com.scandalo.pc.repositorio.RepositorioCartas.Nombre;

/**
 * Importa la carta del local desde una foto o un PDF (CU-24, PC-6). Solo el Dueño, y de a una por negocio. El
 * archivo y la tarea se borran al confirmar o descartar.
 */
@Service
public class ServicioCartas {

	public static final String EN_CURSO = "Ya tenés una carta en curso. Confirmala o descartala antes de subir otra.";

	public static final String NO_ESTA = "Esta carta ya se importó o se descartó.";

	public static final String SIN_REVISAR = "La carta todavía no está para revisar.";

	public static final String SIN_PLATOS = "No hay platos para crear.";

	public static final String REPETIDO = "Hay platos repetidos en la lista.";

	static final int PLATOS_MAXIMOS = 200;

	private static final Logger log = LoggerFactory.getLogger(ServicioCartas.class);

	/** Un plato como lo dejó el Dueño; {@code precio} puede faltar. */
	public record DatosRevisado(String nombre, String categoria, BigDecimal precio) {
	}

	private final RepositorioCartas cartas;

	private final AlmacenArchivos almacen;

	private final LectorOcr lector;

	private final TransactionTemplate transaccion;

	public ServicioCartas(RepositorioCartas cartas, AlmacenArchivos almacen, LectorOcr lector,
			PlatformTransactionManager transacciones) {
		this.cartas = cartas;
		this.almacen = almacen;
		this.lector = lector;
		this.transaccion = new TransactionTemplate(transacciones);
	}

	/** Pone el archivo en la cola de lectura. Reemplaza a una carta que no se pudo leer. */
	public UUID importar(NegocioActivo negocio, Resource archivo) {
		negocio.exigirRol(Rol.DUENO);
		UUID n = negocio.negocioId();
		TipoArchivo tipo = reconocer(archivo);
		// Antes de subir, para no hacer esperar; el control que vale es el de la transacción.
		exigirLugar(cartas.actual(n));
		UUID id = UUID.randomUUID();
		String ruta = n + "/" + id + "." + tipo.extension();
		Optional<Carta> anterior;
		try {
			almacen.guardar(Bucket.COMPROBANTES, ruta, archivo, tipo);
			anterior = transaccion.execute(estado -> {
				cartas.bloquearNegocio(n);
				Optional<Carta> fallida = cartas.actual(n);
				exigirLugar(fallida);
				fallida.ifPresent(c -> cartas.borrar(n, c.id()));
				cartas.insertar(n, negocio.usuarioId(), id, ruta);
				return fallida;
			});
		}
		catch (ErrorDeNegocio e) {
			borrarArchivo(ruta);
			throw e;
		}
		catch (RuntimeException e) {
			borrarArchivo(ruta);
			log.error("No se pudo guardar una carta", e);
			throw new ErrorDeNegocio(503, ServicioComprobantes.NO_SE_SUBIO);
		}
		anterior.ifPresent(c -> borrarArchivo(c.archivo()));
		lector.despertar();
		return id;
	}

	/** La carta en curso con lo que se leyó, o vacío. */
	@Transactional(readOnly = true)
	public Optional<Carta> actual(NegocioActivo negocio) {
		negocio.exigirRol(Rol.DUENO);
		UUID n = negocio.negocioId();
		return cartas.actual(n)
			.map(c -> c.estado() != Estado.POR_REVISAR ? c
					: new Carta(c.id(), c.estado(), c.motivo(), c.cargada(), c.archivo(), cartas.platos(n, c.id())));
	}

	/**
	 * Crea todos los platos o ninguno.
	 * @return cuántos creó
	 */
	public int confirmar(NegocioActivo negocio, UUID id, List<DatosRevisado> datos) {
		negocio.exigirRol(Rol.DUENO);
		UUID n = negocio.negocioId();
		String archivo;
		try {
			archivo = transaccion.execute(estado -> {
				Carta carta = cartas.bloquear(n, id).orElseThrow(ServicioCartas::noEsta);
				if (carta.estado() != Estado.POR_REVISAR) {
					throw new ErrorDeNegocio(409, SIN_REVISAR);
				}
				cartas.crearPlatos(n, validar(n, datos), ServicioPlatos.MARGEN_INICIAL);
				cartas.borrar(n, id);
				return carta.archivo();
			});
		}
		catch (DuplicateKeyException e) {
			// Alguien creó un plato con ese nombre al mismo tiempo.
			throw new ErrorDeNegocio(409, ServicioPlatos.NOMBRE_REPETIDO);
		}
		borrarArchivo(archivo);
		return datos.size();
	}

	/** También mientras se está leyendo: el lector se da cuenta de que ya no está. */
	public void descartar(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.DUENO);
		UUID n = negocio.negocioId();
		borrarArchivo(transaccion.execute(estado -> {
			Carta carta = cartas.bloquear(n, id).orElseThrow(ServicioCartas::noEsta);
			cartas.borrar(n, id);
			return carta.archivo();
		}));
	}

	private static void exigirLugar(Optional<Carta> actual) {
		if (actual.isPresent() && actual.get().estado() != Estado.CON_ERROR) {
			throw new ErrorDeNegocio(409, EN_CURSO);
		}
	}

	/** El error nombra todos los platos que tienen el primer problema encontrado: «platos[3].precio». */
	private List<Revisado> validar(UUID negocioId, List<DatosRevisado> datos) {
		if (datos == null || datos.isEmpty()) {
			throw new ErrorDeNegocio(400, SIN_PLATOS);
		}
		if (datos.size() > PLATOS_MAXIMOS || datos.contains(null)) {
			throw ServicioPlatos.invalido("platos");
		}
		Map<String, List<String>> errores = new LinkedHashMap<>();
		List<Revisado> platos = new ArrayList<>();
		for (int i = 0; i < datos.size(); i++) {
			DatosRevisado d = datos.get(i);
			String nombre = ServicioPlatos.limpiar(d.nombre());
			if (nombre.isEmpty()) {
				anotar(errores, ServicioPlatos.FALTA_NOMBRE, i, "nombre");
			}
			else if (nombre.length() > ServicioPlatos.LARGO_NOMBRE) {
				anotar(errores, ServicioPlatos.NOMBRE_LARGO, i, "nombre");
			}
			BigDecimal precio = null;
			try {
				precio = d.precio() == null ? null : ServicioPlatos.precio(d.precio());
			}
			catch (ErrorDeNegocio e) {
				anotar(errores, ServicioPlatos.PRECIO_INVALIDO, i, "precio");
			}
			platos.add(new Revisado(nombre, ServicioPlatos.categoria(d.categoria()), precio));
		}
		lanzar(400, errores);
		List<Nombre> nombres = cartas.controlarNombres(negocioId, platos.stream().map(Revisado::nombre).toList());
		for (int i = 0; i < nombres.size(); i++) {
			if (nombres.get(i).repetido()) {
				anotar(errores, REPETIDO, i, "nombre");
			}
			else if (nombres.get(i).existente()) {
				anotar(errores, ServicioPlatos.NOMBRE_REPETIDO, i, "nombre");
			}
		}
		lanzar(409, errores);
		return platos;
	}

	private static void anotar(Map<String, List<String>> errores, String mensaje, int i, String campo) {
		errores.computeIfAbsent(mensaje, m -> new ArrayList<>()).add("platos[" + i + "]." + campo);
	}

	private static void lanzar(int estado, Map<String, List<String>> errores) {
		errores.entrySet().stream().findFirst().ifPresent(e -> {
			throw new ErrorDeNegocio(estado, e.getKey(), e.getValue());
		});
	}

	private static TipoArchivo reconocer(Resource archivo) {
		try {
			return TipoArchivo.de(archivo)
				.orElseThrow(() -> new ErrorDeNegocio(400, ManejadorDeErrores.ARCHIVO_MUY_GRANDE));
		}
		catch (IOException e) {
			log.warn("No se pudo leer un archivo recibido", e);
			throw new ErrorDeNegocio(400, ManejadorDeErrores.ARCHIVO_MUY_GRANDE);
		}
	}

	/** Si falla, el archivo queda sin dueño en el almacenamiento, pero el usuario ya no lo ve. */
	private void borrarArchivo(String ruta) {
		try {
			almacen.borrar(Bucket.COMPROBANTES, List.of(ruta));
		}
		catch (RuntimeException e) {
			log.error("Quedó el archivo de una carta: {}", ruta, e);
		}
	}

	private static ErrorDeNegocio noEsta() {
		return new ErrorDeNegocio(404, NO_ESTA);
	}

}
