package com.dawidpawliczek.contracts.event;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.Liquidity;
import com.dawidpawliczek.contracts.RejectReason;
import com.dawidpawliczek.contracts.Side;
import java.nio.ByteBuffer;

public final class AccountEventCodec {

    private AccountEventCodec() {}

    // seq(8) + timestamp(8) + type(1), followed by the type-specific body
    // deposit accepted (type 0, 42B): [header][8B userId][8B clientDepositId][1B asset][8B quantity]
    // deposit rejected (type 1, 42B): [header][8B userId][8B clientDepositId][1B asset][8B quantity]
    // order rejected   (type 2, 34B): [header][8B userId][8B clientOrderId][1B reason]
    // order accepted   (type 3, 59B): [header][8B userId][8B clientOrderId][8B orderId]
    //                                 [1B side][8B price][1B market][8B qty]
    // cancel rejected  (type 4, 33B): [header][8B userId][8B clientOrderId]
    // order filled     (type 5, 59B): [header][8B userId][8B clientOrderId][8B orderId]
    //                                 [1B side][1B liquidity][8B price][8B qty]
    // order cancelled  (type 6, 49B): [header][8B userId][8B clientOrderId][8B orderId][8B cancelledQty]
    // order expired    (type 7, 49B): [header][8B userId][8B clientOrderId][8B orderId][8B expiredQty]
    // balance changed  (type 8, 42B): [header][8B userId][1B asset][8B available][8B reserved]
    private static final int HEADER_SIZE = 8 + 8 + 1;
    private static final int DEPOSIT_BODY_SIZE = 8 + 8 + 1 + 8;
    private static final int ORDER_REJECTED_BODY_SIZE = 8 + 8 + 1;
    private static final int ORDER_ACCEPTED_BODY_SIZE = 8 + 8 + 8 + 1 + 8 + 1 + 8;
    private static final int CANCEL_REJECTED_BODY_SIZE = 8 + 8;
    private static final int ORDER_FILLED_BODY_SIZE = 8 + 8 + 8 + 1 + 1 + 8 + 8;
    private static final int ORDER_CANCELLED_BODY_SIZE = 8 + 8 + 8 + 8;
    private static final int ORDER_EXPIRED_BODY_SIZE = 8 + 8 + 8 + 8;
    private static final int BALANCE_CHANGED_BODY_SIZE = 8 + 1 + 8 + 8;
    private static final byte TYPE_DEPOSIT_ACCEPTED = 0;
    private static final byte TYPE_DEPOSIT_REJECTED = 1;
    private static final byte TYPE_ORDER_REJECTED = 2;
    private static final byte TYPE_ORDER_ACCEPTED = 3;
    private static final byte TYPE_CANCEL_REJECTED = 4;
    private static final byte TYPE_ORDER_FILLED = 5;
    private static final byte TYPE_ORDER_CANCELLED = 6;
    private static final byte TYPE_ORDER_EXPIRED = 7;
    private static final byte TYPE_BALANCE_CHANGED = 8;

    public static byte[] encode(AccountEvent event) {
        ByteBuffer b = ByteBuffer.allocate(HEADER_SIZE + bodySize(event));
        b.putLong(event.seq());
        b.putLong(event.timestamp());
        switch (event) {
            case DepositAccepted a -> {
                b.put(TYPE_DEPOSIT_ACCEPTED);
                b.putLong(a.userId());
                b.putLong(a.clientDepositId());
                b.put(assetByte(a.asset()));
                b.putLong(a.quantity());
            }
            case DepositRejected r -> {
                b.put(TYPE_DEPOSIT_REJECTED);
                b.putLong(r.userId());
                b.putLong(r.clientDepositId());
                b.put(assetByte(r.asset()));
                b.putLong(r.quantity());
            }
            case OrderRejected r -> {
                b.put(TYPE_ORDER_REJECTED);
                b.putLong(r.userId());
                b.putLong(r.clientOrderId());
                b.put((byte) r.reason().ordinal());
            }
            case OrderAccepted a -> {
                b.put(TYPE_ORDER_ACCEPTED);
                b.putLong(a.userId());
                b.putLong(a.clientOrderId());
                b.putLong(a.orderId());
                b.put(sideByte(a.side()));
                b.putLong(a.price());
                b.put((byte) (a.market() ? 1 : 0));
                b.putLong(a.quantity());
            }
            case CancelRejected r -> {
                b.put(TYPE_CANCEL_REJECTED);
                b.putLong(r.userId());
                b.putLong(r.clientOrderId());
            }
            case OrderFilled f -> {
                b.put(TYPE_ORDER_FILLED);
                b.putLong(f.userId());
                b.putLong(f.clientOrderId());
                b.putLong(f.orderId());
                b.put(sideByte(f.side()));
                b.put((byte) (f.liquidity() == Liquidity.MAKER ? 0 : 1));
                b.putLong(f.price());
                b.putLong(f.quantity());
            }
            case OrderCancelled c -> {
                b.put(TYPE_ORDER_CANCELLED);
                b.putLong(c.userId());
                b.putLong(c.clientOrderId());
                b.putLong(c.orderId());
                b.putLong(c.cancelledQuantity());
            }
            case OrderExpired e -> {
                b.put(TYPE_ORDER_EXPIRED);
                b.putLong(e.userId());
                b.putLong(e.clientOrderId());
                b.putLong(e.orderId());
                b.putLong(e.expiredQuantity());
            }
            case BalanceChanged c -> {
                b.put(TYPE_BALANCE_CHANGED);
                b.putLong(c.userId());
                b.put(assetByte(c.asset()));
                b.putLong(c.available());
                b.putLong(c.reserved());
            }
        }
        return b.array();
    }

    public static AccountEvent decode(byte[] payload) {
        ByteBuffer b = ByteBuffer.wrap(payload);
        long seq = b.getLong();
        long timestamp = b.getLong();
        byte type = b.get();
        return switch (type) {
            case TYPE_DEPOSIT_ACCEPTED ->
                new DepositAccepted(seq, timestamp, b.getLong(), b.getLong(), asset(b.get()), b.getLong());
            case TYPE_DEPOSIT_REJECTED ->
                new DepositRejected(seq, timestamp, b.getLong(), b.getLong(), asset(b.get()), b.getLong());
            case TYPE_ORDER_REJECTED ->
                new OrderRejected(seq, timestamp, b.getLong(), b.getLong(), RejectReason.values()[b.get()]);
            case TYPE_ORDER_ACCEPTED ->
                new OrderAccepted(
                        seq,
                        timestamp,
                        b.getLong(),
                        b.getLong(),
                        b.getLong(),
                        side(b.get()),
                        b.getLong(),
                        b.get() == 1,
                        b.getLong());
            case TYPE_CANCEL_REJECTED -> new CancelRejected(seq, timestamp, b.getLong(), b.getLong());
            case TYPE_ORDER_FILLED ->
                new OrderFilled(
                        seq,
                        timestamp,
                        b.getLong(),
                        b.getLong(),
                        b.getLong(),
                        side(b.get()),
                        b.get() == 0 ? Liquidity.MAKER : Liquidity.TAKER,
                        b.getLong(),
                        b.getLong());
            case TYPE_ORDER_CANCELLED ->
                new OrderCancelled(seq, timestamp, b.getLong(), b.getLong(), b.getLong(), b.getLong());
            case TYPE_ORDER_EXPIRED ->
                new OrderExpired(seq, timestamp, b.getLong(), b.getLong(), b.getLong(), b.getLong());
            case TYPE_BALANCE_CHANGED ->
                new BalanceChanged(seq, timestamp, b.getLong(), asset(b.get()), b.getLong(), b.getLong());
            default -> throw new IllegalArgumentException("Unknown account event type: " + type);
        };
    }

    private static int bodySize(AccountEvent event) {
        return switch (event) {
            case DepositAccepted _, DepositRejected _ -> DEPOSIT_BODY_SIZE;
            case OrderRejected _ -> ORDER_REJECTED_BODY_SIZE;
            case OrderAccepted _ -> ORDER_ACCEPTED_BODY_SIZE;
            case CancelRejected _ -> CANCEL_REJECTED_BODY_SIZE;
            case OrderFilled _ -> ORDER_FILLED_BODY_SIZE;
            case OrderCancelled _ -> ORDER_CANCELLED_BODY_SIZE;
            case OrderExpired _ -> ORDER_EXPIRED_BODY_SIZE;
            case BalanceChanged _ -> BALANCE_CHANGED_BODY_SIZE;
        };
    }

    private static byte assetByte(Asset asset) {
        return (byte) (asset == Asset.QUOTE ? 0 : 1);
    }

    private static Asset asset(byte b) {
        return b == 0 ? Asset.QUOTE : Asset.BASE;
    }

    private static byte sideByte(Side side) {
        return (byte) (side == Side.SELL ? 0 : 1);
    }

    private static Side side(byte b) {
        return b == 0 ? Side.SELL : Side.BUY;
    }
}
