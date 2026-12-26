package com.dawidpawliczek.contracts.command;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.SelfTradePrevention;
import com.dawidpawliczek.contracts.Side;
import java.nio.ByteBuffer;

public final class CommandCodec {

    private CommandCodec() {}

    // place  (type 0, 36B): [1B type][8B userId][8B clientOrderId][1B side][8B price][1B market][8B qty][1B stp]
    // cancel (type 1, 17B): [1B type][8B userId][8B clientOrderId]
    // deposit (type 2, 26B) : [1B type][8B userId][8B clientDepositId][1B asset][8B quantity]
    private static final int PLACE_SIZE = 1 + 8 + 8 + 1 + 8 + 1 + 8 + 1;
    private static final int CANCEL_SIZE = 1 + 8 + 8;
    private static final int DEPOSIT_SIZE = 1 + 8 + 8 + 1 + 8;
    private static final byte TYPE_PLACE = 0;
    private static final byte TYPE_CANCEL = 1;
    private static final byte TYPE_DEPOSIT = 2;

    public static byte[] encode(Command command) {
        return switch (command) {
            case PlaceOrderCommand cmd -> {
                ByteBuffer b = ByteBuffer.allocate(PLACE_SIZE);
                b.put(TYPE_PLACE);
                b.putLong(cmd.userId());
                b.putLong(cmd.clientOrderId());
                b.put((byte) (cmd.side() == Side.SELL ? 0 : 1));
                b.putLong(cmd.price());
                b.put((byte) (cmd.market() ? 1 : 0));
                b.putLong(cmd.quantity());
                b.put(cmd.selfTradePrevention().code());
                yield b.array();
            }
            case CancelOrderCommand cmd -> {
                ByteBuffer b = ByteBuffer.allocate(CANCEL_SIZE);
                b.put(TYPE_CANCEL);
                b.putLong(cmd.userId());
                b.putLong(cmd.clientOrderId());
                yield b.array();
            }
            case DepositCommand cmd -> {
                ByteBuffer b = ByteBuffer.allocate(DEPOSIT_SIZE);
                b.put(TYPE_DEPOSIT);
                b.putLong(cmd.userId());
                b.putLong(cmd.clientDepositId());
                b.put((byte) (cmd.asset() == Asset.QUOTE ? 0 : 1));
                b.putLong(cmd.quantity());
                yield b.array();
            }
        };
    }

    public static Command decode(byte[] payload) {
        ByteBuffer b = ByteBuffer.wrap(payload);
        byte type = b.get();
        switch (type) {
            case TYPE_PLACE -> {
                long userId = b.getLong();
                long clientOrderId = b.getLong();
                Side side = b.get() == 0 ? Side.SELL : Side.BUY;
                long price = b.getLong();
                boolean market = b.get() == 1;
                long quantity = b.getLong();
                var selfTradePrevention = SelfTradePrevention.ofCode(b.get());
                return new PlaceOrderCommand(userId, clientOrderId, side, price, market, quantity, selfTradePrevention);
            }
            case TYPE_CANCEL -> {
                long userId = b.getLong();
                long clientOrderId = b.getLong();
                return new CancelOrderCommand(userId, clientOrderId);
            }
            case TYPE_DEPOSIT -> {
                long userId = b.getLong();
                long clientDepositId = b.getLong();
                Asset asset = b.get() == 0 ? Asset.QUOTE : Asset.BASE;
                long quantity = b.getLong();
                return new DepositCommand(userId, clientDepositId, asset, quantity);
            }
            default -> throw new IllegalArgumentException("Unknown order command type: " + type);
        }
    }
}
