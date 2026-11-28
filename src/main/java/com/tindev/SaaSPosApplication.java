package com.tindev;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SaaSPosApplication {

	public static void main(String[] args) {
		SpringApplication.run(SaaSPosApplication.class, args);
	}

}
