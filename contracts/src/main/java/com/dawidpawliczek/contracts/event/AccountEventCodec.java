package com.dawidpawliczek.contracts.event;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.contracts.RejectReason;
import java.nio.ByteBuffer;

public final class AccountEventCodec {

    private AccountEventCodec() {}

    // seq(8) + timestamp(8) + type(1), followed by the type-specific body
    // deposit accepted (type 0, 26B): [header][8B userId][1B asset]
    // deposit rejected (type 1, 26B): [header][8B userId][1B asset]
    // order rejected   (type 2, 34B): [header][8B userId][8B clientOrderId][1B reason]
    // order accepted   (type 3, 41B): [header][8B userId][8B clientOrderId][8B orderId]
    // cancel rejected  (type 4, 33B): [header][8B userId][8B clientOrderId]
    private static final int HEADER_SIZE = 8 + 8 + 1;
    private static final int DEPOSIT_BODY_SIZE = 8 + 1;
    private static final int ORDER_REJECTED_BODY_SIZE = 8 + 8 + 1;
    private static final int ORDER_ACCEPTED_BODY_SIZE = 8 + 8 + 8;
    private static final int CANCEL_REJECTED_BODY_SIZE = 8 + 8;
    private static final byte TYPE_DEPOSIT_ACCEPTED = 0;
    private static final byte TYPE_DEPOSIT_REJECTED = 1;
    private static final byte TYPE_ORDER_REJECTED = 2;
    private static final byte TYPE_ORDER_ACCEPTED = 3;
    private static final byte TYPE_CANCEL_REJECTED = 4;

    public static byte[] encode(AccountEvent event) {
        ByteBuffer b = ByteBuffer.allocate(HEADER_SIZE + bodySize(event));
        b.putLong(event.seq());
        b.putLong(event.timestamp());
        switch (event) {
            case DepositAccepted a -> {
                b.put(TYPE_DEPOSIT_ACCEPTED);
                b.putLong(a.userId());
                b.put(assetByte(a.asset()));
            }
            case DepositRejected r -> {
                b.put(TYPE_DEPOSIT_REJECTED);
                b.putLong(r.userId());
                b.put(assetByte(r.asset()));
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
            }
            case CancelRejected r -> {
                b.put(TYPE_CANCEL_REJECTED);
                b.putLong(r.userId());
                b.putLong(r.clientOrderId());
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
            case TYPE_DEPOSIT_ACCEPTED -> new DepositAccepted(seq, timestamp, b.getLong(), asset(b.get()));
            case TYPE_DEPOSIT_REJECTED -> new DepositRejected(seq, timestamp, b.getLong(), asset(b.get()));
            case TYPE_ORDER_REJECTED ->
                new OrderRejected(seq, timestamp, b.getLong(), b.getLong(), RejectReason.values()[b.get()]);
            case TYPE_ORDER_ACCEPTED -> new OrderAccepted(seq, timestamp, b.getLong(), b.getLong(), b.getLong());
            case TYPE_CANCEL_REJECTED -> new CancelRejected(seq, timestamp, b.getLong(), b.getLong());
            default -> throw new IllegalArgumentException("Unknown account event type: " + type);
        };
    }

    private static int bodySize(AccountEvent event) {
        return switch (event) {
            case DepositAccepted _, DepositRejected _ -> DEPOSIT_BODY_SIZE;
            case OrderRejected _ -> ORDER_REJECTED_BODY_SIZE;
            case OrderAccepted _ -> ORDER_ACCEPTED_BODY_SIZE;
            case CancelRejected _ -> CANCEL_REJECTED_BODY_SIZE;
        };
    }

    private static byte assetByte(Asset asset) {
        return (byte) (asset == Asset.QUOTE ? 0 : 1);
    }

    private static Asset asset(byte b) {
        return b == 0 ? Asset.QUOTE : Asset.BASE;
    }
}
