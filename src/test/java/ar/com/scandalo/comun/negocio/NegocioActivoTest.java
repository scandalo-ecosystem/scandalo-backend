package ar.com.scandalo.comun.negocio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;

/** Control de rol y de plan del negocio activo (SG-5, SG-8, CP-11.3). */
class NegocioActivoTest {

	private static NegocioActivo con(Rol rol, Plan plan) {
		return new NegocioActivo(UUID.randomUUID(), UUID.randomUUID(), rol, plan);
	}

	@ParameterizedTest
	@CsvSource({ "DUENO,DUENO,true", "DUENO,ENCARGADO,true", "DUENO,COCINERO,true", "ENCARGADO,DUENO,false",
			"ENCARGADO,ENCARGADO,true", "ENCARGADO,COCINERO,true", "COCINERO,DUENO,false", "COCINERO,ENCARGADO,false",
			"COCINERO,COCINERO,true" })
	void ordenDeLosRoles(Rol rol, Rol minimo, boolean alcanza) {
		assertThat(rol.alcanza(minimo)).isEqualTo(alcanza);
		if (alcanza) {
			assertThatCode(() -> con(rol, Plan.BASICO).exigirRol(minimo)).doesNotThrowAnyException();
		}
		else {
			assertThatThrownBy(() -> con(rol, Plan.BASICO).exigirRol(minimo))
				.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(403))
				.hasMessage("Tu rol no permite hacer esto.");
		}
	}

	@Test
	void cp113PlanBasicoNoUsaFuncionesAvanzadas() {
		assertThatThrownBy(() -> con(Rol.DUENO, Plan.BASICO).exigirPlanAvanzado())
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(403))
			.hasMessage("Esta función es del plan avanzado. El Dueño puede cambiar el plan del negocio.");
	}

	@Test
	void planAvanzadoSigue() {
		assertThatCode(() -> con(Rol.COCINERO, Plan.AVANZADO).exigirPlanAvanzado()).doesNotThrowAnyException();
	}

}
