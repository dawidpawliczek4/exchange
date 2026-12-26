package com.dawidpawliczek.benchmark;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;
import com.dawidpawliczek.contracts.command.DepositCommand;
import com.dawidpawliczek.contracts.command.PlaceOrderCommand;
import java.util.Random;

public final class Workload {

    static final int USERS = 100;
    static final long DEPOSIT = 1_000_000_000_000_000L;

    private Workload() {}

    public static DepositCommand[] deposits() {
        DepositCommand[] deposits = new DepositCommand[2 * USERS];
        for (int user = 0; user < USERS; user++) {
            deposits[2 * user] = new DepositCommand(user, 2 * user + 1, Asset.QUOTE, DEPOSIT);
            deposits[2 * user + 1] = new DepositCommand(user, 2 * user + 2, Asset.BASE, DEPOSIT);
        }
        return deposits;
    }

    /**
     * @param n    number of orders to generate
     * @param seed RNG seed (fix it for reproducibility)
     * @param spread prices land in [mid-spread, mid+spread]
     * @return deterministic array of place-order commands
     */
    public static PlaceOrderCommand[] generate(int n, int spread, long seed) {
        Random rnd = new Random(seed);
        PlaceOrderCommand[] cmds = new PlaceOrderCommand[n];

        long mid = 10_000; // price level orders cluster around

        for (int i = 0; i < n; i++) {
            Side side = rnd.nextBoolean() ? Side.BUY : Side.SELL;
            long price = mid + (rnd.nextInt(2 * spread + 1) - spread);
            long qty = 1 + rnd.nextInt(10);
            long userId = i % USERS;
            cmds[i] = new PlaceOrderCommand(userId, i + 1, side, price, false, qty, SelfTradePrevention.CANCEL_MAKER);
        }
        return cmds;
    }
}
