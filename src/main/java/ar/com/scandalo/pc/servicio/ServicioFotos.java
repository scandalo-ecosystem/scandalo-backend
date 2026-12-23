package ar.com.scandalo.pc.servicio;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import ar.com.scandalo.comun.archivos.AlmacenArchivos;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.Bucket;
import ar.com.scandalo.comun.archivos.TipoArchivo;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos;

/** Foto de cada plato (PC-1). Los platos funcionan igual si el almacenamiento no responde. */
@Service
public class ServicioFotos {

	public static final String FOTO_INVALIDA = ManejadorDeErrores.FOTO_MUY_GRANDE;

	public static final String NO_SE_SUBIO = "No pudimos subir la foto. Volvé a intentar.";

	/** Más que esto no espera la lista de platos por las fotos. */
	private static final long ESPERA_MS = 3000;

	private static final Logger log = LoggerFactory.getLogger(ServicioFotos.class);

	private final RepositorioPlatos platos;

	private final AlmacenArchivos almacen;

	private final TransactionTemplate transaccion;

	private final Executor hilos = tarea -> Thread.ofVirtual().start(tarea);

	public ServicioFotos(RepositorioPlatos platos, AlmacenArchivos almacen,
			PlatformTransactionManager transacciones) {
		this.platos = platos;
		this.almacen = almacen;
		this.transaccion = new TransactionTemplate(transacciones);
	}

	/** Sube la nueva, la anota en el plato y recién ahí borra la anterior. Devuelve su ruta. */
	public String cambiar(NegocioActivo negocio, UUID platoId, Resource archivo) {
		negocio.exigirRol(Rol.ENCARGADO);
		UUID n = negocio.negocioId();
		TipoArchivo tipo = reconocer(archivo);
		platos.buscar(n, platoId).orElseThrow(ServicioPlatos::noExiste);
		String ruta = n + "/" + UUID.randomUUID() + "." + tipo.extension();
		try {
			almacen.guardar(Bucket.PLATOS, ruta, archivo, tipo);
		}
		catch (AlmacenArchivos.NoDisponible e) {
			// Si la respuesta se perdió, el archivo puede haber quedado.
			borrar(ruta);
			log.error("No se pudo subir la foto del plato {}", platoId, e);
			throw new ErrorDeNegocio(503, NO_SE_SUBIO);
		}
		try {
			borrar(reemplazar(n, platoId, ruta));
			return ruta;
		}
		catch (RuntimeException e) {
			borrar(ruta);
			throw e;
		}
	}

	public void quitar(NegocioActivo negocio, UUID platoId) {
		negocio.exigirRol(Rol.ENCARGADO);
		borrar(reemplazar(negocio.negocioId(), platoId, null));
	}

	/** Si falla, el archivo queda sin dueño, pero nadie lo ve. Null no hace nada. */
	public void borrar(String ruta) {
		if (ruta == null) {
			return;
		}
		try {
			almacen.borrar(Bucket.PLATOS, List.of(ruta));
		}
		catch (RuntimeException e) {
			log.error("Quedó una foto sin plato: {}", ruta, e);
		}
	}

	/** Enlaces temporales por ruta. Vacío si el almacenamiento no responde a tiempo. */
	public Map<String, String> enlaces(Collection<String> rutas) {
		if (rutas.isEmpty()) {
			return Map.of();
		}
		return CompletableFuture.supplyAsync(() -> almacen.enlaces(Bucket.PLATOS, rutas), hilos)
			.orTimeout(ESPERA_MS, TimeUnit.MILLISECONDS)
			.exceptionally(e -> {
				log.warn("Los platos se muestran sin foto", e);
				return Map.of();
			})
			.join();
	}

	/** Devuelve la ruta de la foto anterior, o null. */
	private String reemplazar(UUID negocioId, UUID platoId, String ruta) {
		return transaccion.execute(estado -> {
			String anterior = platos.bloquear(negocioId, platoId)
				.orElseThrow(ServicioPlatos::noExiste)
				.rutaFoto();
			platos.cambiarFoto(negocioId, platoId, ruta);
			return anterior;
		});
	}

	private static TipoArchivo reconocer(Resource archivo) {
		try {
			return TipoArchivo.de(archivo)
				.filter(t -> t != TipoArchivo.PDF)
				.orElseThrow(() -> new ErrorDeNegocio(400, FOTO_INVALIDA, List.of("foto")));
		}
		catch (IOException e) {
			log.warn("No se pudo leer una foto recibida", e);
			throw new ErrorDeNegocio(400, FOTO_INVALIDA, List.of("foto"));
		}
	}

}
