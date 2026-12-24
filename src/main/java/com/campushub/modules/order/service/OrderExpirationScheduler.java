package com.campushub.modules.order.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OrderExpirationScheduler {

    private static final Logger log = LoggerFactory.getLogger(OrderExpirationScheduler.class);

    private final OrderService orderService;

    private final RentalSettlement settlement;
    private final com.campushub.modules.order.repository.OrderRepository orders;

    public OrderExpirationScheduler(OrderService orderService, RentalSettlement settlement,
            com.campushub.modules.order.repository.OrderRepository orders) {
        this.settlement = settlement;
        this.orders = orders;
        this.orderService = orderService;
    }

    @Scheduled(fixedDelayString = "${app.rental.check-interval-ms:60000}", initialDelay = 30000)
    public void checkReturns() {
        var now = java.time.LocalDateTime.now();
        for (Long id : orders.pendingRentalActions(now, now.minusHours(24))) {
            try {
                settlement.inspect(id, null);
            } catch (RuntimeException e) {
                log.warn("Cannot process rental #{}", id, e);
            }
        }
    }

    /**
     * Periodically check and transition orders that exceeded pickup deadline to EXPIRED.
     * Compartments remain OCCUPIED until physically retrieved by administration.
     */
    @Scheduled(fixedRateString = "${app.order.expiration-check-interval-ms:60000}")
    public void runExpirationCheck() {
        try {
            orderService.checkAndExpireOrders();
        } catch (Exception e) {
            log.error("Error during scheduled order expiration check: {}", e.getMessage(), e);
        }
    }
}
