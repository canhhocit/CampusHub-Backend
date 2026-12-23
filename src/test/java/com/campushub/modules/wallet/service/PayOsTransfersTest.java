package com.campushub.modules.wallet.service;

import com.campushub.modules.wallet.entity.PayoutRequest;
import org.junit.jupiter.api.Test;
import vn.payos.core.Page;
import vn.payos.model.v1.payouts.*;
import vn.payos.service.blocking.v1.payouts.PayoutsService;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PayOsTransfersTest {
    @Test
    void timeoutOnlyTriggersLookupAndMismatchesNeverSettle() {
        PayoutsService api = mock(PayoutsService.class);
        PayoutRequest p = new PayoutRequest();
        p.setId(42L);
        p.setBankCode("VCB");
        p.setAccountNumber("0123456");
        p.setAmount(new BigDecimal("100000.00"));
        p.setReferenceCode("CH-test");
        when(api.create(any(PayoutRequests.class), eq("CH-test"))).thenThrow(new RuntimeException("timeout"));
        assertThrows(RuntimeException.class, () -> PayOsTransfers.transfer(api, p, true));
        PayoutTransaction tx = PayoutTransaction.builder().id("tx").referenceId("CH-test")
                .description("CampusHub 42").amount(100000L).toAccountNumber("0123456")
                .toBin("970436").state(PayoutTransactionState.SUCCEEDED).build();
        Payout result = Payout.builder().id("abc").referenceId("CH-test").transactions(List.of(tx))
                .approvalState(PayoutApprovalState.COMPLETED).createdAt("2026-01-01T00:00:00Z").build();
        Page<Payout> page = mock(Page.class);
        when(api.list(any(GetPayoutListParams.class))).thenReturn(page);
        when(page.getItems()).thenReturn(List.of(result));
        when(api.get("abc")).thenReturn(result);
        assertSame(result, PayOsTransfers.transfer(api, p, false));
        tx.setAmount(1L);
        assertNull(PayOsTransfers.transfer(api, p, false));
        tx.setAmount(100000L);
        tx.setToAccountNumber("111111");
        assertNull(PayOsTransfers.transfer(api, p, false));
        when(page.getItems()).thenReturn(List.of());
        assertNull(PayOsTransfers.transfer(api, p, false));
        verify(api, times(1)).create(any(PayoutRequests.class), eq("CH-test"));
    }
}
