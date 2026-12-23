package ar.com.scandalo.in.dominio;

import java.text.Normalizer;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Categorías de los ingredientes (IN-1). Las de base se guardan con su código y las propias del negocio, con
 * el nombre que les puso. Si no se elige una, queda en OTROS.
 */
public final class Categoria {

	public static final String CARNES = "CARNES";

	public static final String PESCADOS = "PESCADOS";

	public static final String FIAMBRES = "FIAMBRES";

	public static final String LACTEOS = "LACTEOS";

	public static final String HUEVOS = "HUEVOS";

	public static final String VERDURAS = "VERDURAS";

	public static final String HARINAS = "HARINAS";

	public static final String ESPECIAS = "ESPECIAS";

	public static final String ACEITES = "ACEITES";

	public static final String DESPENSA = "DESPENSA";

	public static final String BEBIDAS = "BEBIDAS";

	public static final String OTROS = "OTROS";

	public static final int LARGO_MAXIMO = 40;

	/** Código y nombre que ve el usuario; la web usa los mismos nombres. */
	private static final Map<String, String> BASE = new LinkedHashMap<>();
	static {
		BASE.put(CARNES, "Carnes");
		BASE.put(PESCADOS, "Pescados y mariscos");
		BASE.put(FIAMBRES, "Fiambres");
		BASE.put(LACTEOS, "Lácteos");
		BASE.put(HUEVOS, "Huevos");
		BASE.put(VERDURAS, "Frutas y verduras");
		BASE.put(HARINAS, "Harinas y pastas");
		BASE.put(ESPECIAS, "Especias y condimentos");
		BASE.put(ACEITES, "Aceites");
		BASE.put(DESPENSA, "Almacén");
		BASE.put(BEBIDAS, "Bebidas");
		BASE.put(OTROS, "Otros");
	}

	private Categoria() {
	}

	/** El que ve el usuario; el de una categoría propia es ella misma. */
	public static String nombre(String categoria) {
		return BASE.getOrDefault(categoria, categoria);
	}

	public static boolean esDeBase(String categoria) {
		return BASE.containsKey(categoria);
	}

	/**
	 * La que ya existe con ese código o nombre, sin distinguir mayúsculas ni acentos: primero las de base y
	 * después las {@code propias} del negocio.
	 */
	public static Optional<String> existente(String texto, Collection<String> propias) {
		String buscada = comparable(texto);
		return BASE.entrySet()
			.stream()
			.filter(c -> comparable(c.getKey()).equals(buscada) || comparable(c.getValue()).equals(buscada))
			.map(Map.Entry::getKey)
			.findFirst()
			.or(() -> propias.stream().filter(p -> comparable(p).equals(buscada)).findFirst());
	}

	private static String comparable(String texto) {
		return Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
	}

}
