package com.tiny.web.autoconfigure;

import com.tiny.web.ProblemFormatAdvice;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import org.zalando.problem.Problem;

@AutoConfiguration
@ConditionalOnClass({ResponseBodyAdvice.class, Problem.class})
public class TinyWebAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ProblemFormatAdvice.class)
    ProblemFormatAdvice problemFormatAdvice() {
        return new ProblemFormatAdvice();
    }
}
