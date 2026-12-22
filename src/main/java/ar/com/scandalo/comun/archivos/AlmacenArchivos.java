package ar.com.scandalo.comun.archivos;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.core.io.Resource;


/** Archivos de los negocios en buckets privados. Si falla, lanza {@link NoDisponible}. */
public interface AlmacenArchivos {

	enum Bucket {

		COMPROBANTES, PLATOS;

		String nombre() {
			return name().toLowerCase(Locale.ROOT);
		}

	}

	class NoDisponible extends RuntimeException {

		private static final long serialVersionUID = 1L;

		public NoDisponible(String mensaje, Throwable causa) {
			super(mensaje, causa);
		}

	}

	void guardar(Bucket bucket, String ruta, Resource contenido, TipoArchivo tipo);

	/** Los que no existen se ignoran. */
	void borrar(Bucket bucket, List<String> rutas);

	/** Enlace temporal para ver el archivo sin hacerlo público. */
	String enlace(Bucket bucket, String ruta);

	/** Enlaces de una hora para varias imágenes, por ruta. Las que no existen no vienen. */
	Map<String, String> enlaces(Bucket bucket, Collection<String> rutas);

}
