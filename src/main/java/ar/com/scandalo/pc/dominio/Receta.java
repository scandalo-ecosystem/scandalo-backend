package ar.com.scandalo.pc.dominio;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import ar.com.scandalo.in.dominio.Unidad;

/** Ficha de un plato para la cocina: no tiene costos ni precios (PC-7). */
public record Receta(UUID id, String nombre, CategoriaPlato categoria, String rutaFoto, int porciones,
		List<Renglon> renglones) {

	/** {@code cantidad} es la bruta. */
	public record Renglon(String insumo, BigDecimal cantidad, Unidad unidad, BigDecimal merma) {

		/** Lo que queda después de limpiar o cocinar, o null si el insumo no tiene merma. */
		public BigDecimal limpia() {
			return merma.signum() == 0 ? null : ItemReceta.neta(cantidad, merma);
		}

	}

}
