package ar.com.scandalo.sg.servicio;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.archivos.AlmacenArchivos;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.Bucket;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Categoria;
import ar.com.scandalo.sg.dominio.Csv;
import ar.com.scandalo.sg.dominio.PlanCambiado;
import ar.com.scandalo.sg.repositorio.RepositorioConfiguracionNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioConfiguracionNegocio.Archivos;
import ar.com.scandalo.sg.repositorio.RepositorioDescarga;
import ar.com.scandalo.sg.repositorio.RepositorioDescarga.Planilla;
import ar.com.scandalo.sg.repositorio.RepositorioEquipo;
import ar.com.scandalo.sg.repositorio.RepositorioEquipo.DatosDelNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioEquipo.Invitacion;
import ar.com.scandalo.sg.repositorio.RepositorioEquipo.Persona;
import ar.com.scandalo.sg.servicio.ServicioNegocios.DatosNegocio;

/** Configuración del negocio: datos, plan, descarga y eliminación (SG-2, SG-7, SG-8). Todo es del Dueño. */
@Service
public class ServicioConfiguracionNegocio {

	public static final String CAMBIO_EL_EQUIPO = "Cambiaron las personas del negocio. Revisá quiénes pierden el acceso y confirmá de nuevo.";

	public static final String NOMBRE_NO_COINCIDE = "El nombre no coincide con el del negocio.";

	public static final String NO_SE_ELIMINO = "No pudimos eliminar el negocio. Intentá nuevamente en unos minutos.";

	/** Lo que Storage acepta por pedido. */
	static final int ARCHIVOS_POR_PEDIDO = 1000;

	private static final Logger log = LoggerFactory.getLogger(ServicioConfiguracionNegocio.class);

	private final RepositorioConfiguracionNegocio configuracion;

	private final RepositorioDescarga descarga;

	private final RepositorioEquipo equipo;

	private final AlmacenArchivos almacen;

	private final ApplicationEventPublisher eventos;

	public ServicioConfiguracionNegocio(RepositorioConfiguracionNegocio configuracion, RepositorioDescarga descarga,
			RepositorioEquipo equipo, AlmacenArchivos almacen, ApplicationEventPublisher eventos) {
		this.configuracion = configuracion;
		this.descarga = descarga;
		this.equipo = equipo;
		this.almacen = almacen;
		this.eventos = eventos;
	}

	/** Mismas reglas que el alta; el plan tiene su propia operación. */
	@Transactional
	public void modificar(NegocioActivo a, DatosNegocio d) {
		tomar(a);
		configuracion.modificar(a.negocioId(), ServicioNegocios
			.validar(new DatosNegocio(d.nombre(), d.rubro(), d.cuit(), d.moneda(), a.plan().name())));
	}

	/**
	 * El plan básico es para un solo usuario: al pasar, queda quien lo pide y se cancelan las invitaciones.
	 * @param avisados personas e invitaciones que se le mostraron a quien confirma
	 * @throws ErrorDeNegocio 409 si no son las que hay ahora
	 */
	@Transactional
	public void cambiarPlan(NegocioActivo a, Plan plan, Set<UUID> avisados) {
		DatosDelNegocio actual = tomar(a);
		if (actual.plan() == plan) {
			return;
		}
		if (plan == Plan.BASICO) {
			UUID n = a.negocioId();
			Set<UUID> otros = equipo.personas(n)
				.stream()
				.map(Persona::id)
				.filter(id -> !id.equals(a.usuarioId()))
				.collect(Collectors.toSet());
			Set<UUID> invitaciones = equipo.invitaciones(n).stream().map(Invitacion::id).collect(Collectors.toSet());
			Set<UUID> hay = new HashSet<>(otros);
			hay.addAll(invitaciones);
			if (!hay.equals(avisados)) {
				throw new ErrorDeNegocio(409, CAMBIO_EL_EQUIPO);
			}
			otros.forEach(id -> equipo.quitar(n, id));
			invitaciones.forEach(id -> equipo.cerrar(id, "CANCELADA"));
		}
		configuracion.cambiarPlan(a.negocioId(), plan);
		eventos.publishEvent(new PlanCambiado(a.negocioId(), plan));
	}

	/** ZIP con una planilla por tema. */
	@Transactional(readOnly = true)
	public byte[] descargar(NegocioActivo a) {
		a.exigirRol(Rol.DUENO);
		Map<String, Planilla> planillas = descarga.planillas(a.negocioId());
		ByteArrayOutputStream salida = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(salida, StandardCharsets.UTF_8)) {
			for (Map.Entry<String, Planilla> p : planillas.entrySet()) {
				zip.putNextEntry(new ZipEntry(p.getKey() + ".csv"));
				zip.write(Csv.de(p.getValue().encabezados(), conCategorias(p.getValue()))
					.getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return salida.toByteArray();
	}

	/**
	 * Los archivos van al final: si Storage falla, la transacción se deshace y el negocio sigue, para reintentar.
	 * @throws ErrorDeNegocio 400 el nombre no coincide, 503 Storage no respondió
	 */
	@Transactional
	public void eliminar(NegocioActivo a, String nombre) {
		a.exigirRol(Rol.DUENO);
		UUID n = a.negocioId();
		configuracion.bloquearTodo(n);
		if (!tomar(a).nombre().equals(nombre.strip())) {
			throw new ErrorDeNegocio(400, NOMBRE_NO_COINCIDE, List.of("nombre"));
		}
		Archivos archivos = configuracion.archivos(n);
		configuracion.eliminar(n);
		try {
			borrar(Bucket.COMPROBANTES, archivos.comprobantes());
			borrar(Bucket.PLATOS, archivos.fotos());
		}
		catch (AlmacenArchivos.NoDisponible e) {
			log.error("No se pudieron borrar los archivos del negocio {}", n, e);
			throw new ErrorDeNegocio(503, NO_SE_ELIMINO);
		}
	}

	private void borrar(Bucket bucket, List<String> rutas) {
		for (int i = 0; i < rutas.size(); i += ARCHIVOS_POR_PEDIDO) {
			almacen.borrar(bucket, rutas.subList(i, Math.min(rutas.size(), i + ARCHIVOS_POR_PEDIDO)));
		}
	}

	/** Bloquea el negocio y vuelve a mirar el rol: otro Dueño pudo quitarlo mientras esta solicitud esperaba. */
	private DatosDelNegocio tomar(NegocioActivo a) {
		a.exigirRol(Rol.DUENO);
		return equipo.bloquearComoDueno(a.negocioId(), a.usuarioId())
			.orElseThrow(() -> new ErrorDeNegocio(403, NegocioActivo.ROL_INSUFICIENTE));
	}

	/** Las categorías de base de los insumos se guardan con un código. */
	private static List<List<Object>> conCategorias(Planilla p) {
		int columna = p.encabezados().indexOf("Categoría");
		if (columna < 0) {
			return p.filas();
		}
		return p.filas()
			.stream()
			.map(f -> {
				List<Object> fila = new ArrayList<>(f);
				fila.set(columna, Categoria.nombre(f.get(columna).toString()));
				return fila;
			})
			.toList();
	}

}
