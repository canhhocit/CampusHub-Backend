package com.campushub.modules.wallet;

import com.campushub.common.exception.AppException;
import com.campushub.modules.wallet.service.TreasuryService;
import com.campushub.modules.wallet.service.TreasuryService.Command;
import com.campushub.modules.wallet.service.WalletService;
import com.campushub.modules.order.repository.OrderRepository;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "CH_TEST_PG_PASSWORD", matches = ".+")
@ActiveProfiles("test")
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:55437/srs31_it",
    "spring.datasource.driver-class-name=org.postgresql.Driver",
    "spring.datasource.username=postgres", "spring.datasource.password=${CH_TEST_PG_PASSWORD}",
    "spring.jpa.hibernate.ddl-auto=validate", "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
    "spring.flyway.enabled=true", "app.finance.requesters=maker", "app.finance.approvers=reviewer,maker",
    "app.finance.reconcilers=reviewer,maker", "app.finance.destination=TEST ORGANIZATION"
})
@Transactional
class TreasuryPostgresTest {
    @Autowired TreasuryService treasury;
    @Autowired JdbcTemplate jdbc;
    @Autowired WalletService wallets;
    @Autowired OrderRepository orders;
    @Autowired jakarta.persistence.EntityManager em;

    private TreasuryService.Event action(String type, String ticket, String actor, String amount) {
        var key = UUID.randomUUID().toString();
        return treasury.submit(new Command(type, ticket, new BigDecimal(amount), "Test", key), key, actor);
    }

    @Test
    void verifiedCashAndFeeLimitWithIndependentApproval() {
        Long orderId = jdbc.queryForObject("""
            insert into orders(order_number,product_id,buyer_id,seller_id,price_snapshot,status,created_at,updated_at,
              platform_fee,seller_payout,payment_status,order_type)
            select 'IT-31', (select min(id) from products), b.id, s.id, 1000000,'COMPLETED',now(),now(),
                50000,950000,'PAID','PURCHASE' from users b,users s where b.username='user01' and s.username='user02'
            returning id
            """, Long.class);
        var o = orders.findById(orderId).orElseThrow();
        wallets.creditOrderPayout(o);
        em.flush();
        assertEquals(3, treasury.entries(0, orderId).size());
        assertEquals(0, treasury.limits("maker").available().signum());
        var statement = action("STATEMENT", null, "maker", "1000000");
        action("APPROVE", statement.ticket(), "reviewer", "0");
        var limits = treasury.limits("maker");
        assertNull(limits.block(), limits.toString());
        assertEquals(0, limits.available().compareTo(new BigDecimal("50000")));
        var c = new Command("WITHDRAWAL", null, new BigDecimal("50000"), "Test", null);
        var request = treasury.submit(c, "unique", "maker");
        assertEquals(request, treasury.submit(c, "unique", "maker"));
        assertEquals(0, treasury.limits("maker").available().signum());
        action("APPROVE", request.ticket(), "reviewer", "0");
        action("UNKNOWN", request.ticket(), "reviewer", "0");
        assertEquals(0, treasury.limits("maker").reserved().compareTo(new BigDecimal("50000")));
        action("PAID", request.ticket(), "reviewer", "0");
        assertEquals(0, treasury.limits("maker").earned().signum());
        assertEquals(4, treasury.audit(request.ticket()).size());
        assertThrows(AppException.class, () -> action("PAID", request.ticket(), "reviewer", "0"));
    }
}
