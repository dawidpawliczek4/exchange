package com.dawidpawliczek.engine.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.dawidpawliczek.contracts.Asset;
import com.dawidpawliczek.engine.domain.TouchedBalances.Touched;
import com.dawidpawliczek.engine.wire.Snapshot;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class LedgerTest {

    private final Ledger ledger = new Ledger();
    private final TouchedBalances touched = new TouchedBalances();

    @Nested
    class Deposits {

        @Test
        void creditCashAndSucceed() {
            assertTrue(ledger.deposit(42, Asset.QUOTE, 1000, touched));
            assertEquals(1000, ledger.availableCashOf(42));
            assertEquals(0, ledger.availableAssetOf(42));
        }

        @Test
        void creditAssetIndependentlyOfCash() {
            ledger.deposit(42, Asset.QUOTE, 1000, touched);
            assertTrue(ledger.deposit(42, Asset.BASE, 7, touched));
            assertEquals(1000, ledger.availableCashOf(42));
            assertEquals(7, ledger.availableAssetOf(42));
        }

        @Test
        void accumulatePerUser() {
            ledger.deposit(42, Asset.QUOTE, 1000, touched);
            assertTrue(ledger.deposit(42, Asset.QUOTE, 500, touched));
            ledger.deposit(7, Asset.QUOTE, 300, touched);
            assertEquals(1500, ledger.availableCashOf(42));
            assertEquals(300, ledger.availableCashOf(7));
        }

        @Test
        void zeroQuantityIsRejected() {
            assertFalse(ledger.deposit(42, Asset.QUOTE, 0, touched));
            assertEquals(0, ledger.availableCashOf(42));
        }

        @Test
        void negativeQuantityIsRejected() {
            assertFalse(ledger.deposit(42, Asset.QUOTE, -5, touched));
            assertEquals(0, ledger.availableCashOf(42));
        }

        @Test
        void overflowIsRejectedAndTheBalanceUntouched() {
            ledger.deposit(42, Asset.QUOTE, Long.MAX_VALUE, touched);
            assertFalse(ledger.deposit(42, Asset.QUOTE, 1, touched));
            assertEquals(Long.MAX_VALUE, ledger.availableCashOf(42));
        }
    }

    @Nested
    class Reservations {

        @Test
        void takeFromTheBalanceAndReleaseRestoresIt() {
            ledger.deposit(42, Asset.QUOTE, 1000, touched);
            assertTrue(ledger.reserveCash(42, 400, touched));
            assertEquals(600, ledger.availableCashOf(42));
            assertEquals(400, ledger.reservedCashOf(42));
            ledger.releaseCash(42, 400, touched);
            assertEquals(1000, ledger.availableCashOf(42));
            assertEquals(0, ledger.reservedCashOf(42));
        }

        @Test
        void beyondTheBalanceFailWithoutChanges() {
            ledger.deposit(42, Asset.QUOTE, 1000, touched);
            assertFalse(ledger.reserveCash(42, 1001, touched));
            assertEquals(1000, ledger.availableCashOf(42));
            assertEquals(0, ledger.reservedCashOf(42));
        }

        @Test
        void forAnUnknownUserFail() {
            assertFalse(ledger.reserveCash(42, 1, touched));
            assertFalse(ledger.reserveAsset(42, 1, touched));
        }

        @Test
        void ofANegativeAmountFailWithoutCrediting() {
            ledger.deposit(42, Asset.QUOTE, 1000, touched);
            ledger.deposit(42, Asset.BASE, 1000, touched);
            assertFalse(ledger.reserveCash(42, -5, touched));
            assertFalse(ledger.reserveAsset(42, -5, touched));
            assertEquals(1000, ledger.availableCashOf(42));
            assertEquals(1000, ledger.availableAssetOf(42));
        }

        @Test
        void ofAssetTakeFromAssetOnly() {
            ledger.deposit(42, Asset.QUOTE, 1000, touched);
            ledger.deposit(42, Asset.BASE, 10, touched);
            assertTrue(ledger.reserveAsset(42, 4, touched));
            assertEquals(6, ledger.availableAssetOf(42));
            assertEquals(4, ledger.reservedAssetOf(42));
            assertEquals(1000, ledger.availableCashOf(42));
            assertEquals(0, ledger.reservedCashOf(42));
        }

        @Test
        void releaseBeyondTheReservationFailsLoud() {
            ledger.deposit(42, Asset.QUOTE, 1000, touched);
            ledger.deposit(42, Asset.BASE, 10, touched);
            assertTrue(ledger.reserveCash(42, 400, touched));
            assertTrue(ledger.reserveAsset(42, 4, touched));
            assertThrows(IllegalStateException.class, () -> ledger.releaseCash(42, 401, touched));
            assertThrows(IllegalStateException.class, () -> ledger.releaseAsset(42, 5, touched));
        }
    }

    @Nested
    class Settlement {

        @Test
        void creditsTheReceivingLegsAndTakesThePayingLegsFromReserved() {
            ledger.deposit(1, Asset.QUOTE, 1000, touched);
            ledger.deposit(2, Asset.BASE, 10, touched);
            assertTrue(ledger.reserveCash(1, 500, touched));
            assertTrue(ledger.reserveAsset(2, 5, touched));

            ledger.settle(1, 2, 100, 5, touched);

            assertEquals(500, ledger.availableCashOf(1));
            assertEquals(0, ledger.reservedCashOf(1));
            assertEquals(5, ledger.availableAssetOf(1));
            assertEquals(500, ledger.availableCashOf(2));
            assertEquals(5, ledger.availableAssetOf(2));
            assertEquals(0, ledger.reservedAssetOf(2));
        }

        @Test
        void ofAPartialFillLeavesTheRemainderReserved() {
            ledger.deposit(1, Asset.QUOTE, 1000, touched);
            ledger.deposit(2, Asset.BASE, 10, touched);
            assertTrue(ledger.reserveCash(1, 500, touched));
            assertTrue(ledger.reserveAsset(2, 5, touched));

            ledger.settle(1, 2, 100, 2, touched);

            assertEquals(300, ledger.reservedCashOf(1));
            assertEquals(3, ledger.reservedAssetOf(2));
        }

        @Test
        void beyondTheReservationFailsLoud() {
            ledger.deposit(1, Asset.QUOTE, 1000, touched);
            ledger.deposit(2, Asset.BASE, 10, touched);
            assertTrue(ledger.reserveCash(1, 500, touched));
            assertTrue(ledger.reserveAsset(2, 5, touched));

            assertThrows(IllegalStateException.class, () -> ledger.settle(1, 2, 101, 5, touched));
        }

        @Test
        void ofASelfTradeNetsToStart() {
            ledger.deposit(42, Asset.QUOTE, 1000, touched);
            ledger.deposit(42, Asset.BASE, 10, touched);
            assertTrue(ledger.reserveCash(42, 500, touched));
            assertTrue(ledger.reserveAsset(42, 5, touched));

            ledger.settle(42, 42, 100, 5, touched);

            assertEquals(1000, ledger.availableCashOf(42));
            assertEquals(10, ledger.availableAssetOf(42));
            assertEquals(0, ledger.reservedCashOf(42));
            assertEquals(0, ledger.reservedAssetOf(42));
        }
    }

    @Nested
    class MissingWallets {

        @Test
        void zeroReservationSucceedsAndCreatesNone() {
            assertTrue(ledger.reserveCash(42, 0, touched));
            assertTrue(ledger.reserveAsset(42, 0, touched));
            assertFalse(ledger.walletHashMap.containsKey(42L));
            assertTrue(touched.list().isEmpty());
        }

        @Test
        void failedReservationCreatesNone() {
            assertFalse(ledger.reserveCash(42, 1, touched));
            assertFalse(ledger.walletHashMap.containsKey(42L));
        }

        @Test
        void releaseAndSettleFailLoud() {
            assertThrows(IllegalStateException.class, () -> ledger.releaseCash(42, 1, touched));
            assertThrows(IllegalStateException.class, () -> ledger.releaseAsset(42, 1, touched));
            ledger.deposit(1, Asset.QUOTE, 100, touched);
            assertThrows(IllegalStateException.class, () -> ledger.settle(1, 42, 100, 1, touched));
        }
    }

    @Nested
    class FirstTouchOrder {

        @Test
        void recordsEachBalanceOnce() {
            ledger.deposit(1, Asset.QUOTE, 1000, new TouchedBalances());
            ledger.deposit(2, Asset.BASE, 10, new TouchedBalances());

            ledger.reserveCash(1, 500, touched);
            ledger.reserveAsset(2, 5, touched);
            ledger.settle(1, 2, 100, 3, touched);
            ledger.settle(1, 2, 100, 2, touched);
            ledger.releaseCash(1, 0, touched);

            assertEquals(
                    List.of(
                            new Touched(1, Asset.QUOTE),
                            new Touched(2, Asset.BASE),
                            new Touched(1, Asset.BASE),
                            new Touched(2, Asset.QUOTE)),
                    touched.list());
        }

        @Test
        void settlementTouchesBothLegsOfBothParties() {
            ledger.deposit(1, Asset.QUOTE, 1000, new TouchedBalances());
            ledger.deposit(2, Asset.BASE, 10, new TouchedBalances());
            ledger.reserveCash(1, 500, new TouchedBalances());
            ledger.reserveAsset(2, 5, new TouchedBalances());

            ledger.settle(1, 2, 100, 5, touched);

            assertEquals(
                    List.of(
                            new Touched(1, Asset.BASE),
                            new Touched(1, Asset.QUOTE),
                            new Touched(2, Asset.QUOTE),
                            new Touched(2, Asset.BASE)),
                    touched.list());
        }

        @Test
        void failedOperationsTouchNothing() {
            ledger.deposit(42, Asset.QUOTE, 0, touched);
            ledger.reserveCash(42, 1, touched);
            assertTrue(touched.list().isEmpty());
        }
    }

    @Nested
    class Restore {

        @Test
        void loadsAllFourAmounts() {
            ledger.restore(List.of(new Snapshot.WalletBalance(42, 1000, 7, 30, 2)));

            assertEquals(1000, ledger.availableCashOf(42));
            assertEquals(7, ledger.availableAssetOf(42));
            assertEquals(30, ledger.reservedCashOf(42));
            assertEquals(2, ledger.reservedAssetOf(42));
        }

        @Test
        void failsOnANonEmptyLedger() {
            ledger.deposit(42, Asset.QUOTE, 1000, touched);

            assertThrows(
                    IllegalStateException.class,
                    () -> ledger.restore(List.of(new Snapshot.WalletBalance(7, 1, 1, 0, 0))));
        }
    }
}
