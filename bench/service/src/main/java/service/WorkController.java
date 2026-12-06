package service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class WorkController {

    private static final Logger logger = LoggerFactory.getLogger(WorkController.class);

    @GetMapping("/work/{id}")
    Result work(@PathVariable long id, @RequestParam(defaultValue = "10") int lines) {
        MDC.put("request", Long.toString(id));
        try {
            for (var step = 0; step < lines; step++) {
                logger.info("order {} step {}", id, step);
            }
            return new Result(id, lines);
        } finally {
            MDC.remove("request");
        }
    }

    record Result(long id, int lines) {
    }

}
