package ar.com.scandalo;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/** Cuenta las consultas que salen hacia la base: cada una es un viaje de 120 ms en producción (RNF-01). */
@TestConfiguration(proxyBeanMethods = false)
public class ConsultasContadas {

	public static final AtomicInteger CONSULTAS = new AtomicInteger();

	@Bean
	static BeanPostProcessor contador() {
		return new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String nombre) {
				return bean instanceof DataSource d ? new DelegatingDataSource(d) {
					@Override
					public Connection getConnection() throws java.sql.SQLException {
						return contada(super.getConnection());
					}
				} : bean;
			}
		};
	}

	private static Connection contada(Connection real) {
		return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
				new Class<?>[] { Connection.class }, (proxy, metodo, args) -> {
					if (metodo.getName().equals("prepareStatement")) {
						CONSULTAS.incrementAndGet();
					}
					try {
						return metodo.invoke(real, args);
					}
					catch (InvocationTargetException e) {
						throw e.getCause();
					}
				});
	}

}

