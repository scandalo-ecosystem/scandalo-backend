package ar.com.scandalo.comun.error;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Convierte los errores en respuestas con el formato {mensaje, detalles}. */
@RestControllerAdvice
public class ManejadorDeErrores {

	public static final String DATOS_INVALIDOS = "Revisá los datos ingresados.";

	public record RespuestaError(String mensaje, List<String> detalles) {
	}

	@ExceptionHandler(ErrorDeNegocio.class)
	ResponseEntity<RespuestaError> deNegocio(ErrorDeNegocio e) {
		return ResponseEntity.status(e.estado()).body(new RespuestaError(e.getMessage(), e.detalles()));
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<RespuestaError> invalidos(MethodArgumentNotValidException e) {
		List<String> campos = e.getBindingResult().getFieldErrors().stream().map(f -> f.getField()).sorted().toList();
		return ResponseEntity.badRequest().body(new RespuestaError(DATOS_INVALIDOS, campos));
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<RespuestaError> ilegible(HttpMessageNotReadableException e) {
		return ResponseEntity.badRequest().body(new RespuestaError(DATOS_INVALIDOS, List.of()));
	}

}
