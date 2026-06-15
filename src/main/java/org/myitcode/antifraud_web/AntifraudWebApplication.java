package org.myitcode.antifraud_web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class AntifraudWebApplication {
    public static void main(String[] args) {
        SpringApplication.run(AntifraudWebApplication.class, args);
    }
}