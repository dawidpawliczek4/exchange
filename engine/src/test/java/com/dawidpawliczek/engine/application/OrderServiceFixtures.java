package com.dawidpawliczek.engine.application;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.contracts.command.Command;
import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;

final class OrderServiceFixtures {

    static final long SEED = 1_000_000;

    private OrderServiceFixtures() {}

    static void submit(OrderService service, Command cmd, long offset) throws InterruptedException {
        service.submit(cmd, offset).join();
    }

    static void seed(OrderService service, long offset, long... userIds) throws InterruptedException {
        for (long userId : userIds) {
            submit(service, new DepositCommand(userId, 1, Asset.QUOTE, SEED), offset++);
            submit(service, new DepositCommand(userId, 2, Asset.BASE, SEED), offset++);
        }
    }

    @SuppressWarnings("unchecked")
    static <E extends Throwable> void raise(Throwable failure) throws E {
        throw (E) failure;
    }

    static PlaceOrderCommand sell(long userId, long clientOrderId, long price, long quantity) {
        return new PlaceOrderCommand(
                userId, clientOrderId, Side.SELL, price, false, quantity, SelfTradePrevention.CANCEL_MAKER);
    }

    static PlaceOrderCommand buy(long userId, long clientOrderId, long price, long quantity) {
        return new PlaceOrderCommand(
                userId, clientOrderId, Side.BUY, price, false, quantity, SelfTradePrevention.CANCEL_MAKER);
    }
}
