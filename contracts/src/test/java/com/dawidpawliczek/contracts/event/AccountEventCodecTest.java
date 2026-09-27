package com.dawidpawliczek.contracts.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.RejectReason;
import org.junit.jupiter.api.Test;

class AccountEventCodecTest {

    @Test
    void depositAcceptedRoundTrip() {
        var event = new DepositAccepted(7, 1_700_000_000_000L, 42, Asset.QUOTE);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void depositRejectedRoundTrip() {
        var event = new DepositRejected(8, 1_700_000_000_001L, 42, Asset.BASE);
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
        var event = new OrderAccepted(11, 1_700_000_000_004L, 42, 1001, 7);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void cancelRejectedRoundTrip() {
        var event = new CancelRejected(12, 1_700_000_000_005L, 42, 1001);
        assertEquals(event, AccountEventCodec.decode(AccountEventCodec.encode(event)));
    }

    @Test
    void sizesArePerType() {
        assertEquals(26, AccountEventCodec.encode(new DepositAccepted(1, 0, 42, Asset.QUOTE)).length);
        assertEquals(26, AccountEventCodec.encode(new DepositRejected(1, 0, 42, Asset.BASE)).length);
        assertEquals(34, AccountEventCodec.encode(new OrderRejected(1, 0, 42, 1, RejectReason.NSF)).length);
        assertEquals(41, AccountEventCodec.encode(new OrderAccepted(1, 0, 42, 1, 2)).length);
        assertEquals(33, AccountEventCodec.encode(new CancelRejected(1, 0, 42, 1)).length);
    }

    @Test
    void rejectsUnknownEventType() {
        var stale = new byte[26];
        stale[16] = 9;
        assertThrows(IllegalArgumentException.class, () -> AccountEventCodec.decode(stale));
    }
}
