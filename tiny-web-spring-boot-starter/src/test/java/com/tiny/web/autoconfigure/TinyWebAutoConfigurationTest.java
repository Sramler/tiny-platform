package com.tiny.web.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import com.tiny.web.ProblemFormatAdvice;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class TinyWebAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TinyWebAutoConfiguration.class));

    @Test
    void contributesProblemAdviceOnce() {
        contextRunner.run(context -> assertThat(context).hasSingleBean(ProblemFormatAdvice.class));
    }
}
