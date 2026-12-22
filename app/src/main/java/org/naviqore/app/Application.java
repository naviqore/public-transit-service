package org.naviqore.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.Map;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class Application {

    static void main(String[] args) {
        SpringApplication application = new SpringApplication(Application.class);
        // a thread of the scheduler for each kind of update, also where another file replaces application.properties
        application.setDefaultProperties(Map.of("spring.task.scheduling.pool.size", "2"));
        application.run(args);
    }

}
