package com.dawidpawliczek.contracts.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Liquidity;
import com.dawidpawliczek.contracts.RejectReason;
import com.dawidpawliczek.contracts.Side;
import org.junit.jupiter.api.Test;

class AccountEventCodecTest {

    @Test
    void depositAcceptedRoundTrip() {
        var event = new DepositAccepted(7, 1_700_000_000_000L, 42, 9001, Asset.QUOTE, 1000);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void depositRejectedRoundTrip() {
        var event = new DepositRejected(8, 1_700_000_000_001L, 42, 9002, Asset.BASE, -5);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void orderRejectedRoundTrip() {
        var event = new OrderRejected(9, 1_700_000_000_002L, 42, 1001, RejectReason.NSF);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void duplicateClientOrderIdRejectionRoundTrip() {
        var event = new OrderRejected(10, 1_700_000_000_003L, 42, 1001, RejectReason.DUPLICATE_CLIENT_ORDER_ID);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void orderAcceptedRoundTrip() {
        var event = new OrderAccepted(11, 1_700_000_000_004L, 42, 1001, 7, Side.BUY, 101, false, 8);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void marketOrderAcceptedRoundTrip() {
        var event = new OrderAccepted(12, 1_700_000_000_005L, 42, 1002, 8, Side.SELL, 0, true, 3);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void cancelRejectedRoundTrip() {
        var event = new CancelRejected(13, 1_700_000_000_006L, 42, 1001);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void makerFillRoundTrip() {
        var event = new OrderFilled(14, 1_700_000_000_007L, 42, 1001, 7, Side.SELL, Liquidity.MAKER, 100, 5);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void takerFillRoundTrip() {
        var event = new OrderFilled(15, 1_700_000_000_008L, 43, 2001, 9, Side.BUY, Liquidity.TAKER, 100, 5);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void orderCancelledRoundTrip() {
        var event = new OrderCancelled(16, 1_700_000_000_009L, 42, 1001, 7, 3);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void invalidOrderRejectionRoundTrip() {
        var event = new OrderRejected(17, 1_700_000_000_010L, 42, 1003, RejectReason.INVALID_ORDER);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void orderExpiredRoundTrip() {
        var event = new OrderExpired(18, 1_700_000_000_011L, 42, 1004, 9, 6);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void balanceChangedRoundTrip() {
        var event = new BalanceChanged(19, 1_700_000_000_012L, 42, Asset.BASE, 995, 5);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void sizesArePerType() {
        assertEquals(42, AccountEventCodec.encode(new DepositAccepted(1, 0, 42, 1, Asset.QUOTE, 1)).length);
        assertEquals(42, AccountEventCodec.encode(new DepositRejected(1, 0, 42, 1, Asset.BASE, 1)).length);
        assertEquals(34, AccountEventCodec.encode(new OrderRejected(1, 0, 42, 1, RejectReason.NSF)).length);
        assertEquals(59, AccountEventCodec.encode(new OrderAccepted(1, 0, 42, 1, 2, Side.BUY, 1, false, 1)).length);
        assertEquals(33, AccountEventCodec.encode(new CancelRejected(1, 0, 42, 1)).length);
        assertEquals(
                59, AccountEventCodec.encode(new OrderFilled(1, 0, 42, 1, 2, Side.BUY, Liquidity.TAKER, 1, 1)).length);
        assertEquals(49, AccountEventCodec.encode(new OrderCancelled(1, 0, 42, 1, 2, 1)).length);
        assertEquals(49, AccountEventCodec.encode(new OrderExpired(1, 0, 42, 1, 2, 1)).length);
        assertEquals(42, AccountEventCodec.encode(new BalanceChanged(1, 0, 42, Asset.QUOTE, 1, 1)).length);
    }

    @Test
    void rejectsUnknownEventType() {
        var stale = new byte[34];
        stale[16] = 9;
        assertThrows(IllegalArgumentException.class, () -> AccountEventCodec.decode(stale));
    }
}
