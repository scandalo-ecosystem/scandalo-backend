package ar.com.scandalo.comun.repositorio;

/** Expresiones SQL para comparar textos escritos por el usuario. */
public final class TextoSql {

	private TextoSql() {
	}

	/** Minúsculas y sin acentos; la ñ sigue siendo otra letra. */
	public static String sinAcentos(String expresion) {
		return "lower(translate(" + expresion + ", 'ÁÉÍÓÚÜÑáéíóúü', 'AEIOUUñaeiouu'))";
	}

}
