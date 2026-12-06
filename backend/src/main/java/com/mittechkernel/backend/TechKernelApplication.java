package com.mittechkernel.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TechKernelApplication {

	public static void main(String[] args) {
		SpringApplication.run(TechKernelApplication.class, args);
	}

}
