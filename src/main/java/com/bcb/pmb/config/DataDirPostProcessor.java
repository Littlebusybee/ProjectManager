package com.bcb.pmb.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Creates the data directory before any bean (in particular the SQLite DataSource) is built.
 *
 * SQLite does not create missing parent directories: without this, pointing
 * --pmb.data-dir (or PMB_DATA_DIR) at a fresh folder fails at startup with
 * "path to '...\prjmngbom.db' does not exist". Runs after the property files are
 * loaded, so ${PMB_DATA_DIR:./data} is already resolved here.
 */
public class DataDirPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        String dir = env.getProperty("pmb.data-dir");
        if (dir == null || dir.isBlank()) {
            return;
        }
        Path path = Paths.get(dir).toAbsolutePath().normalize();
        if (Files.isDirectory(path)) {
            return;
        }
        try {
            Files.createDirectories(path);
            System.out.println("[pmb] data directory created: " + path);
        } catch (IOException e) {
            throw new IllegalStateException("[pmb] cannot create data directory " + path + ": " + e.getMessage(), e);
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
