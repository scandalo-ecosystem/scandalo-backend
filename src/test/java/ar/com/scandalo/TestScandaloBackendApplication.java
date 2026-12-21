package ar.com.scandalo;

import org.springframework.boot.SpringApplication;

public class TestScandaloBackendApplication {

	public static void main(String[] args) {
		SpringApplication.from(ScandaloBackendApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
