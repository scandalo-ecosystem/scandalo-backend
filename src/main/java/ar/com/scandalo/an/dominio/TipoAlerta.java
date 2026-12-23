package ar.com.scandalo.an.dominio;

import java.util.Arrays;
import java.util.List;

import ar.com.scandalo.comun.dominio.Rol;

/** Tipos de alerta y desde qué rol se ven (AN-1, AN-5). */
public enum TipoAlerta {

	AUMENTO_PRECIO(Rol.ENCARGADO), MARGEN_EN_RIESGO(Rol.DUENO), STOCK_BAJO(Rol.ENCARGADO), OCR_PENDIENTE(Rol.ENCARGADO);

	private final Rol minimo;

	TipoAlerta(Rol minimo) {
		this.minimo = minimo;
	}

	public boolean visiblePara(Rol rol) {
		return rol.alcanza(minimo);
	}

	public static List<TipoAlerta> visibles(Rol rol) {
		return Arrays.stream(values()).filter(t -> t.visiblePara(rol)).toList();
	}

}
