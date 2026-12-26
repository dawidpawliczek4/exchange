package com.dawidpawliczek.engine.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.engine.fact.BalanceChanged;
import com.dawidpawliczek.engine.fact.Cancelled;
import com.dawidpawliczek.engine.fact.Deposited;
import com.dawidpawliczek.engine.fact.Fact;
import com.dawidpawliczek.engine.fact.Matched;
import com.dawidpawliczek.engine.fact.Rested;
import com.dawidpawliczek.engine.wire.CancelRecord;
import com.dawidpawliczek.engine.wire.DepositRecord;
import com.dawidpawliczek.engine.wire.PlaceRecord;
import com.dawidpawliczek.engine.wire.WalRecord;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;

class EngineConservationTest {

    private static final int USERS = 4;
    private static final int CLIENT_ORDER_IDS = 30;
    private static final int MAX_COMMANDS = 300;

    private record Account(long userId, Asset asset) {}

    private record Balance(long available, long reserved) {}

    private static final class RestingOrder {
        final long userId;
        final Side side;
        final long price;
        long remaining;

        RestingOrder(Rested rested) {
            this.userId = rested.userId();
            this.side = rested.side();
            this.price = rested.price();
            this.remaining = rested.remainingQuantity();
        }

        Account reserves() {
            return new Account(userId, side == Side.BUY ? Asset.QUOTE : Asset.BASE);
        }

        long reserved() {
            return side == Side.BUY ? price * remaining : remaining;
        }
    }

    private static final class Model {
        final Map<Asset, Long> deposited = new EnumMap<>(Asset.class);
        final Map<Account, Balance> balances = new HashMap<>();
        final Map<Long, RestingOrder> book = new HashMap<>();

        void observe(Fact fact) {
            switch (fact) {
                case Deposited d -> deposited.merge(d.asset(), d.quantity(), Long::sum);
                case BalanceChanged b ->
                    balances.put(new Account(b.userId(), b.asset()), new Balance(b.available(), b.reserved()));
                case Rested r -> book.put(r.orderId(), new RestingOrder(r));
                case Matched m -> {
                    assertNotEquals(m.makerUserId(), m.takerUserId(), "self-trade " + m);
                    var maker = book.get(m.makerOrderId());
                    maker.remaining -= m.quantity();
                    if (maker.remaining == 0) book.remove(m.makerOrderId());
                }
                case Cancelled c -> book.remove(c.orderId());
                default -> {}
            }
        }

        long held(Asset asset) {
            return balances.entrySet().stream()
                    .filter(e -> e.getKey().asset() == asset)
                    .mapToLong(e -> e.getValue().available() + e.getValue().reserved())
                    .sum();
        }

        Map<Account, Long> reservedByTheBook() {
            var reserved = new HashMap<Account, Long>();
            for (var order : book.values()) {
                reserved.merge(order.reserves(), order.reserved(), Long::sum);
            }
            return reserved;
        }

        Map<Account, Long> reservedInWallets() {
            var reserved = new HashMap<Account, Long>();
            balances.forEach((account, balance) -> {
                if (balance.reserved() != 0) reserved.put(account, balance.reserved());
            });
            return reserved;
        }
    }

    @Property
    void fundsAreConservedReservationsMatchTheBookAndNobodyTradesWithThemselves(
            @ForAll("commands") List<WalRecord> commands) {
        var engine = new Engine();
        var model = new Model();

        for (int step = 0; step < commands.size(); step++) {
            var command = commands.get(step);
            engine.apply(command).forEach(model::observe);
            String at = "after step " + step + ": " + command;

            for (Asset asset : Asset.values()) {
                assertEquals(model.deposited.getOrDefault(asset, 0L), model.held(asset), asset + " held " + at);
            }
            model.balances.forEach((account, balance) -> assertTrue(
                    balance.available() >= 0 && balance.reserved() >= 0, account + " is " + balance + " " + at));
            assertEquals(model.reservedByTheBook(), model.reservedInWallets(), "reservations " + at);
        }
    }

    @Provide
    Arbitrary<List<WalRecord>> commands() {
        Arbitrary<Long> user = Arbitraries.longs().between(1, USERS);
        Arbitrary<Long> clientOrderId = Arbitraries.longs().between(1, CLIENT_ORDER_IDS);
        Arbitrary<Side> side = Arbitraries.of(Side.class);
        Arbitrary<SelfTradePrevention> mode = Arbitraries.of(SelfTradePrevention.class);
        Arbitrary<Long> price = Arbitraries.longs().between(95, 105);
        Arbitrary<Long> quantity = Arbitraries.longs().between(1, 10);

        Arbitrary<WalRecord> deposit = Combinators.combine(
                        user, Arbitraries.of(Asset.class), Arbitraries.longs().between(1, 2_000))
                .as((u, asset, amount) -> new DepositRecord(u, 1, asset, amount, 0, 0));
        Arbitrary<WalRecord> limit = Combinators.combine(user, clientOrderId, side, price, quantity, mode)
                .as((u, id, s, p, q, m) -> new PlaceRecord(u, id, s, p, false, q, m, 0, 0));
        Arbitrary<WalRecord> market = Combinators.combine(user, clientOrderId, side, quantity, mode)
                .as((u, id, s, q, m) -> new PlaceRecord(u, id, s, 0, true, q, m, 0, 0));
        Arbitrary<WalRecord> cancel =
                Combinators.combine(user, clientOrderId).as((u, id) -> new CancelRecord(id, u, 0, 0));

        return Arbitraries.frequencyOf(
                        Tuple.of(2, deposit), Tuple.of(5, limit), Tuple.of(1, market), Tuple.of(2, cancel))
                .list()
                .ofMaxSize(MAX_COMMANDS);
    }
}
