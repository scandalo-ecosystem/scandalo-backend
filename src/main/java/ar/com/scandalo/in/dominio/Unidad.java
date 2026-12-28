package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;

/**
 * Unidades de medida y su conversión entre g y kg y entre ml y L (IN-7). Los resultados son exactos:
 * quien los guarda los redondea al final de su cálculo.
 */
public enum Unidad {

	KG(Magnitud.MASA, 3), G(Magnitud.MASA, 0), L(Magnitud.VOLUMEN, 3), ML(Magnitud.VOLUMEN, 0),
	UNIDAD(Magnitud.CONTEO, 0);

	private enum Magnitud {
		MASA, VOLUMEN, CONTEO
	}

	private final Magnitud magnitud;

	/** Potencia de diez respecto de la unidad menor: 1 kg = 10³ g. */
	private final int potencia;

	Unidad(Magnitud magnitud, int potencia) {
		this.magnitud = magnitud;
		this.potencia = potencia;
	}

	/** Como la ve el usuario. */
	public String simbolo() {
		return switch (this) {
			case KG -> "kg";
			case G -> "g";
			case L -> "L";
			case ML -> "ml";
			case UNIDAD -> "unidad";
		};
	}

	public boolean esCompatible(Unidad otra) {
		return magnitud == otra.magnitud;
	}

	/** Pasa una cantidad de esta unidad a {@code destino}: 250 g → 0,250 kg. */
	public BigDecimal convertir(BigDecimal cantidad, Unidad destino) {
		return cantidad.scaleByPowerOfTen(pasoHacia(destino));
	}

	/** Pasa un precio por esta unidad a precio por {@code destino}: $ 8.400 por kg → $ 8,40 por g. */
	public BigDecimal convertirPrecio(BigDecimal precio, Unidad destino) {
		return precio.scaleByPowerOfTen(-pasoHacia(destino));
	}

	private int pasoHacia(Unidad destino) {
		if (!esCompatible(destino)) {
			throw new IllegalArgumentException("No se puede convertir de " + this + " a " + destino);
		}
		return potencia - destino.potencia;
	}

}
