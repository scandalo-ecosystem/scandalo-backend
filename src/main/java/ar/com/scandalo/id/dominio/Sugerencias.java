package ar.com.scandalo.id.dominio;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import ar.com.scandalo.in.dominio.Unidad;

/**
 * Propone un insumo para cada renglón: primero el que se eligió la última vez para la misma descripción
 * del proveedor y, si no hay, el que coincide por nombre (ID-3).
 */
public final class Sugerencias {

	private static final Set<String> SIN_VALOR = Set.of("de", "del", "la", "las", "el", "los", "y", "con", "en", "x");

	/** Insumo del negocio con el que se puede vincular un renglón. */
	public record Candidato(UUID id, String nombre, Unidad unidad) {
	}

	private record Insumo(Candidato candidato, List<String> palabras) {
	}

	private final Map<UUID, Insumo> insumos;

	private final Map<String, UUID> compras;

	/** {@code compras}: insumo elegido por última vez para cada descripción, ya pasada por {@link #clave}. */
	public Sugerencias(List<Candidato> candidatos, Map<String, UUID> compras) {
		this.insumos = candidatos.stream()
			.map(c -> new Insumo(c, palabras(c.nombre())))
			.collect(Collectors.toMap(i -> i.candidato().id(), Function.identity()));
		this.compras = compras;
	}

	/** Insumo sugerido, o null si ninguno es claro. */
	public UUID para(String descripcion, Unidad unidad) {
		Insumo anterior = insumos.get(compras.get(clave(descripcion)));
		if (anterior != null && compatible(anterior, unidad)) {
			return anterior.candidato().id();
		}
		List<String> leidas = palabras(descripcion);
		List<Insumo> posibles = insumos.values()
			.stream()
			.filter(i -> compatible(i, unidad) && coincide(i.palabras(), leidas))
			.toList();
		int mejor = posibles.stream().mapToInt(i -> i.palabras().size()).max().orElse(0);
		List<Insumo> mejores = posibles.stream().filter(i -> i.palabras().size() == mejor).toList();
		return mejores.size() == 1 ? mejores.getFirst().candidato().id() : null;
	}

	/** Descripción sin mayúsculas, acentos ni signos, para comparar dos comprobantes. */
	public static String clave(String descripcion) {
		return Normalizer.normalize(descripcion.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
			.replaceAll("\\p{M}", "")
			.replaceAll("[^a-z0-9]+", " ")
			.strip();
	}

	/**
	 * Un nombre de una sola palabra tiene que ser la primera de la descripción: «Sal» no es «MANTECA SIN
	 * SAL».
	 */
	private static boolean coincide(List<String> nombre, List<String> leidas) {
		if (nombre.isEmpty() || leidas.isEmpty()) {
			return false;
		}
		return nombre.size() == 1 ? nombre.getFirst().equals(leidas.getFirst()) : leidas.containsAll(nombre);
	}

	private static boolean compatible(Insumo insumo, Unidad unidad) {
		return unidad == null || unidad.esCompatible(insumo.candidato().unidad());
	}

	/** Palabras que distinguen un producto, en singular. */
	private static List<String> palabras(String texto) {
		return Arrays.stream(clave(texto).split(" "))
			.filter(p -> !p.isEmpty() && !SIN_VALOR.contains(p))
			.map(p -> p.length() > 3 && p.endsWith("s") ? p.substring(0, p.length() - 1) : p)
			.distinct()
			.toList();
	}

}
