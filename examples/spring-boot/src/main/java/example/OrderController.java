package example;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OrderController {

    private static final Logger logger = LoggerFactory.getLogger(OrderController.class);

    @GetMapping("/orders/{id}")
    Order order(@PathVariable long id) {
        MDC.put("order", Long.toString(id));
        try {
            logger.info("order {} requested", id);
            var order = new Order(id, "alice", 3);
            logger.debug("order {} has {} items", id, order.items());
            return order;
        } finally {
            MDC.remove("order");
        }
    }

    @PreDestroy
    void stopping() {
        logger.info("order service stopping");
    }

    record Order(long id, String customer, int items) {
    }

}
