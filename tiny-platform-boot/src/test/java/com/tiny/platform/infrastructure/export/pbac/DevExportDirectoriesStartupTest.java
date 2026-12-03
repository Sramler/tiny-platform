package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.boot.TinyPlatformBootApplication;
import com.tiny.platform.infrastructure.export.config.ExportConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;

import static org.assertj.core.api.Assertions.assertThat;

class DevExportDirectoriesStartupTest {
    @Test
    void devLoadsBothPrivateDirectoriesAndInitializesExportStorage(@TempDir Path workspace) throws Exception {
        Path root = workspace.toRealPath();
        Path exportRoot = root.resolve(".local/runtime/native-export");
        // The test classpath also contains its own application.yaml. Load the boot module's compiled resources.
        var bootClasses = TinyPlatformBootApplication.class.getProtectionDomain().getCodeSource().getLocation().toURI();
        try (var context = new SpringApplicationBuilder(Probe.class).web(WebApplicationType.NONE)
                .run("--spring.config.location=" + bootClasses.resolve("application.yaml"),
                        "--spring.profiles.active=dev", "--user.dir=" + root,
                        "--logging.file.path=" + root.resolve("logs"))) {
            var environment = context.getEnvironment();
            Path staging = Path.of(environment.getRequiredProperty("tiny.export.native.staging-directory"));
            Path scratch = Path.of(environment.getRequiredProperty("tiny.export.native.scratch-directory"));
            assertThat(staging).isEqualTo(exportRoot.resolve("staging"));
            assertThat(scratch).isEqualTo(exportRoot.resolve("scratch"));

            var ownerOnly = PosixFilePermissions.fromString("rwx------");
            Files.createDirectories(scratch, PosixFilePermissions.asFileAttribute(ownerOnly));
            new ExportConfig().exportPrivateTemporaryFiles(scratch.toString(), 1024);
            new NativeExportConfiguration().nativeExportFiles(staging.toString(), 1024, 3072);
            assertThat(Files.getPosixFilePermissions(staging)).isEqualTo(ownerOnly);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Probe { }
}
