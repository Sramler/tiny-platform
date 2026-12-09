package com.tiny.platform.infrastructure.workflow;

import org.camunda.bpm.spring.boot.starter.property.CamundaBpmProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Deployment channel convergence guard. The classpath SpringAutoDeployment rail must stay
 * switched off so every new process definition version goes through the governed
 * /process/models/{id}/validate -> /deploy rail (PBAC + skeleton gate + audit + receipt).
 *
 * <p>Binds the main application.yaml directly: test/resources/application.yaml only
 * activates the test profile and would otherwise shadow the production config.</p>
 */
class CamundaDeploymentChannelTest {

    @Test
    void autoDeploymentIsDisabledInApplicationYaml() throws IOException {
        var resource = new FileSystemResource("src/main/resources/application.yaml");
        assertThat(resource.exists()).as("main application.yaml must be bound directly").isTrue();

        var environment = new StandardEnvironment();
        for (var source : new YamlPropertySourceLoader().load("application", resource)) {
            environment.getPropertySources().addFirst(source);
        }
        CamundaBpmProperties properties = Binder.get(environment)
            .bind("camunda.bpm", Bindable.of(CamundaBpmProperties.class))
            .get();

        assertThat(properties.isAutoDeploymentEnabled()).isFalse();
    }
}
