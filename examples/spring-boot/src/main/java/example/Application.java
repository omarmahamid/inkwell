package example;

import inkwell.InkwellLoggerFactory;
import org.slf4j.LoggerFactory;
import org.slf4j.bridge.SLF4JBridgeHandler;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        System.setProperty("org.springframework.boot.logging.LoggingSystem", "none");
        SLF4JBridgeHandler.removeHandlersForRootLogger();
        SLF4JBridgeHandler.install();
        var logging = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
        SpringApplication.getShutdownHandlers().add(logging::stop);
        SpringApplication.run(Application.class, args);
    }

}
