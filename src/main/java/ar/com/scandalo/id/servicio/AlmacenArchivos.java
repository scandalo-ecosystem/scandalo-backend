package ar.com.scandalo.id.servicio;

import java.util.List;

import org.springframework.core.io.Resource;

import ar.com.scandalo.id.dominio.TipoArchivo;

/** Bucket privado con los comprobantes originales. Si falla, lanza {@link NoDisponible}. */
public interface AlmacenArchivos {

	class NoDisponible extends RuntimeException {

		private static final long serialVersionUID = 1L;

		public NoDisponible(String mensaje, Throwable causa) {
			super(mensaje, causa);
		}

	}

	void guardar(String ruta, Resource contenido, TipoArchivo tipo);

	/** Los que no existen se ignoran. */
	void borrar(List<String> rutas);

	/** Enlace temporal para ver el archivo sin hacerlo público. */
	String enlace(String ruta);

}
