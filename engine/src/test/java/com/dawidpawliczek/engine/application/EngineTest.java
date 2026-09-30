package com.dawidpawliczek.engine.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.domain.Order;
import com.dawidpawliczek.engine.fact.Accepted;
import com.dawidpawliczek.engine.fact.BalanceChanged;
import com.dawidpawliczek.engine.fact.CancelFailed;
import com.dawidpawliczek.engine.fact.Deposited;
import com.dawidpawliczek.engine.fact.Matched;
import com.dawidpawliczek.engine.fact.Rested;
import com.dawidpawliczek.engine.wire.CancelRecord;
import com.dawidpawliczek.engine.wire.DepositRecord;
import com.dawidpawliczek.engine.wire.PlaceRecord;
import java.util.List;
import org.junit.jupiter.api.Test;

class EngineTest {

    private static final long TS = 1_756_800_000_000L;

    private final Engine engine = new Engine();

    @Test
    void depositCreditsAndReportsTheBalance() {
        var facts = engine.apply(new DepositRecord(7, Asset.QUOTE, 1_000, 0, TS));

        assertEquals(List.of(new Deposited(7, Asset.QUOTE, 1_000), new BalanceChanged(7, Asset.QUOTE, 1_000)), facts);
    }

    @Test
    void crossingLimitsTradeAndSettleWithoutAThread() {
        engine.apply(new DepositRecord(7, Asset.BASE, 10, 0, TS));
        engine.apply(new DepositRecord(9, Asset.QUOTE, 1_000, 1, TS));

        var sell = engine.apply(place(0, 7, 1, Side.SELL, 100, 5, 2));
        assertEquals(
                List.of(
                        new Accepted(0, 7, 1, Side.SELL, 100, false, 5),
                        new Rested(0, 7, 1, Side.SELL, 100, 5),
                        new BalanceChanged(7, Asset.BASE, 5)),
                sell);

        var buy = engine.apply(place(1, 9, 1, Side.BUY, 100, 5, 3));
        assertEquals(
                List.of(
                        new Accepted(1, 9, 1, Side.BUY, 100, false, 5),
                        new Matched(0, 7, 1, 1, 9, 1, Side.BUY, 100, 5),
                        new BalanceChanged(9, Asset.QUOTE, 500),
                        new BalanceChanged(9, Asset.BASE, 5),
                        new BalanceChanged(7, Asset.QUOTE, 500)),
                buy);
    }

    @Test
    void cancelOfAnUnknownOrderFails() {
        assertEquals(List.of(new CancelFailed(7, 42)), engine.apply(new CancelRecord(42, 7, 0, TS)));
    }

    private static PlaceRecord place(
            long id, long userId, long clientOrderId, Side side, long price, long quantity, long sourceOffset) {
        return new PlaceRecord(new Order(id, userId, clientOrderId, side, price, false, quantity), sourceOffset, TS);
    }
}
