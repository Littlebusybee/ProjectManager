package com.bcb.pmb;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Project & BOM Cost Manager  PrjMngBOM
 *
 * Run with:
 *   java -jar pmb.jar                       SQLite by default, data in ./data
 *   PMB_PROFILE=postgres java -jar pmb.jar  switch to PostgreSQL
 */
@SpringBootApplication
public class PmbApplication {

    public static void main(String[] args) {
        SpringApplication.run(PmbApplication.class, args);
    }
}
