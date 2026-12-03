package com.tiny.platform.numbering.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = "com.tiny.platform.numbering", excludeName = {
    "com.tiny.platform.scheduling.starter.SchedulingAutoConfiguration",
    "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration",
    "org.camunda.bpm.spring.boot.starter.CamundaBpmAutoConfiguration",
    "com.tiny.platform.workflow.starter.WorkflowAutoConfiguration"
})
@EnableMethodSecurity
@EnableScheduling
public class TinyNumberingServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(TinyNumberingServerApplication.class, args);
    }
}
